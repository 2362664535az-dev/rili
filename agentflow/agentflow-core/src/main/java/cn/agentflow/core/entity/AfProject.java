package cn.agentflow.core.entity;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AfProject {
    private Long id;
    private String name;
    private String description;
    private String repoPath;
    private String defaultBranch;
    private String sandboxImage;
    private Integer maxConcurrentRuns;
    private Long dailyTokenLimit;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
