package cn.agentflow.core.service;

import cn.agentflow.api.dto.UpdateTaskRequest;
import cn.agentflow.core.config.AgentFlowCoreConfig;
import cn.agentflow.core.mapper.AfProjectMapper;
import cn.agentflow.core.mapper.AfRunMapper;
import cn.agentflow.core.mapper.AfScheduleTaskMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

// Opt in with a disposable local MySQL database containing the AgentFlow business tables.
@EnabledIfEnvironmentVariable(named = "AGENTFLOW_TEST_MYSQL_URL",
    matches = "jdbc:mysql://127\\.0\\.0\\.1:\\d+/agentflow_business_test")
class ScheduleTaskMySqlConcurrencyTest {
    @Test
    void dependencyEditReadsPredecessorCommittedByPreviousLockHolder() throws Exception {
        var dataSource = new DriverManagerDataSource(System.getenv("AGENTFLOW_TEST_MYSQL_URL"), "root", "");
        var jdbc = new JdbcTemplate(dataSource);
        var transactions = new DataSourceTransactionManager(dataSource);
        var transactionTemplate = new TransactionTemplate(transactions);
        SqlSessionFactory factory = new AgentFlowCoreConfig().agentFlowSqlSessionFactory(dataSource);
        factory.getConfiguration().addMapper(AfScheduleTaskMapper.class);
        factory.getConfiguration().addMapper(AfProjectMapper.class);
        var session = new SqlSessionTemplate(factory);
        var tasks = session.getMapper(AfScheduleTaskMapper.class);
        var projects = session.getMapper(AfProjectMapper.class);

        String projectName = "dag-concurrency-" + UUID.randomUUID();
        jdbc.update("INSERT INTO af_project(name, repo_path) VALUES(?, 'test-only')", projectName);
        Long projectId = jdbc.queryForObject("SELECT id FROM af_project WHERE name = ?", Long.class, projectName);
        ExecutorService worker = Executors.newSingleThreadExecutor();
        try {
            jdbc.update("""
                INSERT INTO af_schedule_task(project_id, creator_id, title, prompt, scheduled_at, end_at)
                VALUES (?, 1, 'A', 'test', NOW(), NOW()), (?, 1, 'B', 'test', NOW(), NOW())
                """, projectId, projectId);
            List<Long> ids = jdbc.queryForList("SELECT id FROM af_schedule_task WHERE project_id = ? ORDER BY id", Long.class, projectId);
            Long a = ids.get(0);
            Long b = ids.get(1);

            CountDownLatch secondReachedLock = new CountDownLatch(1);
            AfProjectMapper observedProjects = mock(AfProjectMapper.class, delegatesTo(projects));
            doAnswer(invocation -> {
                secondReachedLock.countDown();
                return projects.lockByIdForUpdate(projectId);
            }).when(observedProjects).lockByIdForUpdate(projectId);
            var target = new ScheduleTaskService(observedProjects, tasks, mock(AfRunMapper.class),
                new DagValidator(new ObjectMapper()), mock(ReconciliationService.class), mock(EventPublisherService.class));
            var proxy = new ProxyFactory(target);
            proxy.setProxyTargetClass(true);
            var transactionalAdvice = new TransactionInterceptor();
            transactionalAdvice.setTransactionManager(transactions);
            transactionalAdvice.setTransactionAttributeSource(new AnnotationTransactionAttributeSource());
            proxy.addAdvice(transactionalAdvice);
            var service = (ScheduleTaskService) proxy.getProxy();

            var patch = new UpdateTaskRequest();
            patch.setVersion(0);
            patch.setDependsOnTaskIds(List.of(a));
            AtomicReference<Future<Exception>> result = new AtomicReference<>();
            transactionTemplate.executeWithoutResult(status -> {
                projects.lockByIdForUpdate(projectId);
                jdbc.update("UPDATE af_schedule_task SET depends_on_json = JSON_ARRAY(?), version = version + 1 WHERE id = ?", b, a);
                result.set(worker.submit(() -> {
                    try {
                        service.updateTask(b, patch);
                        return null;
                    } catch (Exception error) {
                        return error;
                    }
                }));
                await(secondReachedLock);
            });

            assertThat(result.get().get(10, SECONDS))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("循环依赖");
            assertThat(tasks.findById(b).getDependsOnJson()).isNull();
        } finally {
            worker.shutdownNow();
            jdbc.update("DELETE FROM af_schedule_task WHERE project_id = ?", projectId);
            jdbc.update("DELETE FROM af_project WHERE id = ?", projectId);
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(10, SECONDS)).isTrue();
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new AssertionError(error);
        }
    }
}
