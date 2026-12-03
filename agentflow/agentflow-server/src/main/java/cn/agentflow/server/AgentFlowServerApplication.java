package cn.agentflow.server;

import cn.ponfee.disjob.id.snowflake.db.DbSnowflakeIdGenerator;
import cn.ponfee.disjob.supervisor.configuration.EnableSupervisor;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

import static cn.ponfee.disjob.supervisor.dao.SupervisorDataSourceConfig.SPRING_BEAN_NAME_JDBC_TEMPLATE;

@SpringBootApplication(scanBasePackages = "cn.agentflow")
@DbSnowflakeIdGenerator(jdbcTemplateRef = SPRING_BEAN_NAME_JDBC_TEMPLATE)
@EnableSupervisor
public class AgentFlowServerApplication {

    static {
        System.setProperty("app.name", "agentflow-server");
    }

    public static void main(String[] args) {
        SpringApplication.run(AgentFlowServerApplication.class, args);
    }
}
