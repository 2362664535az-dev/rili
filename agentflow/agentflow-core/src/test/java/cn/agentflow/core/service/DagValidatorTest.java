package cn.agentflow.core.service;

import cn.agentflow.core.entity.AfScheduleTask;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DagValidatorTest {

    private final DagValidator validator = new DagValidator(new ObjectMapper());

    @Test
    void acceptsValidDagDependencies() {
        AfScheduleTask t1 = AfScheduleTask.builder().id(1L).dependsOnJson("[]").build();
        AfScheduleTask t2 = AfScheduleTask.builder().id(2L).dependsOnJson("[1]").build();

        assertThatCode(() -> validator.validateNoCycle(List.of(t1, t2), null, List.of(1L, 2L)))
            .doesNotThrowAnyException();
    }

    @Test
    void rejectsCyclicDependency() {
        AfScheduleTask t1 = AfScheduleTask.builder().id(1L).dependsOnJson("[]").build();
        AfScheduleTask t2 = AfScheduleTask.builder().id(2L).dependsOnJson("[1]").build();
        AfScheduleTask t3 = AfScheduleTask.builder().id(3L).dependsOnJson("[2]").build();

        assertThatThrownBy(() -> validator.validateNoCycle(List.of(t1, t2, t3), 1L, List.of(3L)))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("循环依赖");
    }

    @Test
    void rejectsSelfDependency() {
        AfScheduleTask t1 = AfScheduleTask.builder().id(1L).dependsOnJson("[]").build();
        assertThatThrownBy(() -> validator.validateNoCycle(List.of(t1), 1L, List.of(1L)))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("自身");
    }
}
