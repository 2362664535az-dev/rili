package cn.agentflow.api.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class CreateProjectRequest {
    @NotBlank(message = "项目名称不能为空")
    private String name;

    private String description;

    @NotBlank(message = "Git 仓库路径不能为空")
    private String repoPath;

    private String defaultBranch = "main";

    private String sandboxImage = "agentflow-sandbox:latest";

    @Min(1)
    private Integer maxConcurrentRuns = 3;

    @Min(1000)
    private Long dailyTokenLimit = 2000000L;
}
