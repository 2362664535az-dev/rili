package cn.agentflow.worker;

import cn.ponfee.disjob.worker.configuration.EnableWorker;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication(scanBasePackages = "cn.agentflow")
@EnableWorker
public class AgentFlowWorkerApplication {

    static {
        System.setProperty("app.name", "agentflow-worker");
    }

    public static void main(String[] args) {
        SpringApplication.run(AgentFlowWorkerApplication.class, args);
    }
}
