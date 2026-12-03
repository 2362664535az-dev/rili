package cn.agentflow.server.controller;

import cn.agentflow.api.dto.ApiResponse;
import cn.agentflow.core.service.AgentFlowMetrics;
import cn.ponfee.disjob.core.worker.Worker;
import cn.ponfee.disjob.registry.SupervisorRegistry;
import cn.ponfee.disjob.supervisor.dao.SupervisorDataSourceConfig;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.sql.DataSource;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Live Disjob cluster topology, worker load distribution, and Micrometer observability API.
 */
@RestController
@RequestMapping("/api/v1/cluster")
public class ClusterMonitorController {

    private final SupervisorRegistry supervisorRegistry;
    private final JdbcTemplate disjobJdbc;
    private final JdbcTemplate agentFlowJdbc;
    private final AgentFlowMetrics metrics;

    public ClusterMonitorController(
        SupervisorRegistry supervisorRegistry,
        @Qualifier(SupervisorDataSourceConfig.SPRING_BEAN_NAME_JDBC_TEMPLATE) JdbcTemplate disjobJdbc,
        @Qualifier("agentFlowDataSource") DataSource agentFlowDataSource,
        AgentFlowMetrics metrics
    ) {
        this.supervisorRegistry = supervisorRegistry;
        this.disjobJdbc = disjobJdbc;
        this.agentFlowJdbc = new JdbcTemplate(agentFlowDataSource);
        this.metrics = metrics;
    }

    @GetMapping("/overview")
    public ApiResponse<Map<String, Object>> overview() {
        List<Map<String, Object>> controlWorkers = formatWorkers(supervisorRegistry.getAliveServers("agentflow-control"));
        List<Map<String, Object>> codingWorkers = formatWorkers(supervisorRegistry.getAliveServers("agentflow-coding"));

        List<Map<String, Object>> schedJobs = disjobJdbc.queryForList(
            "SELECT job_id AS jobId, `group` AS workerGroup, job_name AS jobName, job_status AS jobStatus, " +
            "trigger_type AS triggerType, trigger_value AS triggerValue, collision_strategy AS collisionStrategy " +
            "FROM sched_job WHERE job_id >= 2001000000000000000 ORDER BY job_id ASC"
        );

        List<Map<String, Object>> instanceStats = disjobJdbc.queryForList(
            "SELECT job_id AS jobId, COUNT(*) AS totalInstances, " +
            "SUM(CASE WHEN run_type = 4 THEN 1 ELSE 0 END) AS eventDrivenCount, " +
            "SUM(CASE WHEN run_status = 40 THEN 1 ELSE 0 END) AS finishedCount, " +
            "SUM(CASE WHEN run_status = 20 THEN 1 ELSE 0 END) AS runningCount " +
            "FROM sched_instance WHERE job_id >= 2001000000000000000 GROUP BY job_id"
        );

        List<Map<String, Object>> workerDistribution = agentFlowJdbc.queryForList(
            "SELECT IFNULL(lease_owner, 'unassigned') AS workerId, COUNT(*) AS runCount, " +
            "SUM(CASE WHEN status = 'SUCCEEDED' THEN 1 ELSE 0 END) AS succeededCount, " +
            "SUM(CASE WHEN status = 'WAITING_APPROVAL' THEN 1 ELSE 0 END) AS waitingApprovalCount, " +
            "SUM(CASE WHEN status = 'RUNNING' THEN 1 ELSE 0 END) AS runningCount " +
            "FROM af_run GROUP BY lease_owner ORDER BY runCount DESC LIMIT 10"
        );

        Map<String, Object> runSummary = agentFlowJdbc.queryForMap(
            "SELECT COUNT(*) AS totalRuns, " +
            "IFNULL(SUM(CASE WHEN status='RUNNING' THEN 1 ELSE 0 END), 0) AS runningRuns, " +
            "IFNULL(SUM(CASE WHEN status='WAITING_APPROVAL' THEN 1 ELSE 0 END), 0) AS waitingApprovalRuns, " +
            "IFNULL(SUM(CASE WHEN status='SUCCEEDED' THEN 1 ELSE 0 END), 0) AS succeededRuns, " +
            "IFNULL(SUM(CASE WHEN status='FAILED' THEN 1 ELSE 0 END), 0) AS failedRuns, " +
            "IFNULL(SUM(CASE WHEN attempt_no > 1 THEN 1 ELSE 0 END), 0) AS recoveredRuns " +
            "FROM af_run"
        );

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("controlWorkers", controlWorkers);
        result.put("codingWorkers", codingWorkers);
        result.put("schedJobs", schedJobs);
        result.put("instanceStats", instanceStats);
        result.put("workerDistribution", workerDistribution);
        result.put("runSummary", runSummary);
        result.put("metrics", metrics.snapshot());
        return ApiResponse.ok(result);
    }

    private List<Map<String, Object>> formatWorkers(List<Worker> workers) {
        if (workers == null) return List.of();
        return workers.stream().map(w -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("group", w.getGroup());
            m.put("workerId", w.getWorkerId());
            m.put("host", w.getHost());
            m.put("port", w.getPort());
            m.put("address", w.getHost() + ":" + w.getPort());
            return m;
        }).toList();
    }
}
