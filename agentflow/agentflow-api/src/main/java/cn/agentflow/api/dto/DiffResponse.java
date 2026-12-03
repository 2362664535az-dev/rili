package cn.agentflow.api.dto;

import lombok.Builder;
import lombok.Data;

import java.util.List;

@Data
@Builder
public class DiffResponse {
    private Long runId;
    private Long taskId;
    private String branchName;
    private String status;
    private String summaryOutput;
    private String diffContent;
    private List<FileChangeStat> files;
    private int totalAdditions;
    private int totalDeletions;

    @Data
    @Builder
    public static class FileChangeStat {
        private String path;
        private int additions;
        private int deletions;
    }
}
