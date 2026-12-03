package cn.agentflow.core.sandbox;

import cn.agentflow.api.dto.DiffResponse;
import cn.agentflow.core.config.AgentFlowProperties;
import cn.agentflow.core.entity.AfProject;
import cn.agentflow.core.service.RedisDistributedLock;
import lombok.Builder;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Manages isolated Git Worktrees and branches per Agent Run with Redis distributed locking
 * so concurrent coding tasks and multi-instance Server merges never corrupt repository state.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class GitWorktreeManager {

    private final AgentFlowProperties properties;
    private final RedisDistributedLock distributedLock;

    private final ScheduledExecutorService gitWatchdog = Executors.newScheduledThreadPool(1, r -> {
        Thread t = new Thread(r, "af-git-cmd-watchdog");
        t.setDaemon(true);
        return t;
    });

    @Data
    @Builder
    public static class WorktreeInfo {
        private String branchName;
        private Path worktreePath;
    }

    @Data
    @Builder
    public static class DiffResult {
        private String diffContent;
        private List<DiffResponse.FileChangeStat> files;
        private int totalAdditions;
        private int totalDeletions;
    }

    private String lockKey(Path repoPath) {
        return "agentflow:lock:git:" + Integer.toHexString(repoPath.toAbsolutePath().normalize().toString().hashCode());
    }

    public WorktreeInfo prepareWorktree(AfProject project, Long taskId, Long runId, String existingBranch) {
        Path repoPath = Path.of(project.getRepoPath()).toAbsolutePath().normalize();
        if (!Files.isDirectory(repoPath.resolve(".git"))) {
            throw new IllegalStateException("Git 仓库不存在或未初始化: " + repoPath);
        }

        String branchName = (existingBranch != null && !existingBranch.isBlank())
            ? existingBranch
            : "agent/task-" + taskId + "-run-" + runId;
        Path worktreeDir = Path.of(properties.getWorktreeRoot(), "project-" + project.getId(), "run-" + runId)
            .toAbsolutePath().normalize();

        // leaseTime(12s) < waitTimeout(35s) ensures waiting workers survive even if the lock-holder gets kill -9'd mid-operation
        return distributedLock.executeWithLock(lockKey(repoPath), Duration.ofSeconds(12), Duration.ofSeconds(35), () -> {
            try {
                Files.createDirectories(worktreeDir.getParent());

                if (Files.isDirectory(worktreeDir) && Files.exists(worktreeDir.resolve(".git"))) {
                    log.info("[GitWorktree] Reusing existing worktree {} on branch {}", worktreeDir, branchName);
                    return WorktreeInfo.builder().branchName(branchName).worktreePath(worktreeDir).build();
                }

                runGit(repoPath, "worktree", "prune");
                boolean branchExists = runGitQuiet(repoPath, "show-ref", "--verify", "--quiet", "refs/heads/" + branchName) == 0;
                String baseBranch = (project.getDefaultBranch() == null || project.getDefaultBranch().isBlank())
                    ? "main" : project.getDefaultBranch();

                if (branchExists) {
                    runGit(repoPath, "worktree", "add", "--force", worktreeDir.toString(), branchName);
                } else {
                    runGit(repoPath, "worktree", "add", "-b", branchName, worktreeDir.toString(), baseBranch);
                }
                log.info("[GitWorktree] Created worktree {} on branch {} (base={})", worktreeDir, branchName, baseBranch);
                return WorktreeInfo.builder().branchName(branchName).worktreePath(worktreeDir).build();
            } catch (IOException e) {
                throw new RuntimeException("创建 Git Worktree 目录失败: " + e.getMessage(), e);
            }
        });
    }

    public boolean commitAllChangesIfAny(Path worktreePath, String commitMessage) {
        String status = runGit(worktreePath, "status", "--porcelain");
        if (status == null || status.isBlank()) {
            return false;
        }
        runGit(worktreePath, "add", "-A");
        runGit(worktreePath, "-c", "user.name=AgentFlow Bot", "-c", "user.email=bot@agentflow.local",
            "commit", "-m", commitMessage);
        log.info("[GitWorktree] Auto-committed changes in {}", worktreePath);
        return true;
    }

    public DiffResult extractDiff(Path repoPath, String baseBranch, String branchName) {
        String base = (baseBranch == null || baseBranch.isBlank()) ? "main" : baseBranch;
        String range = base + "..." + branchName;

        String diffContent = runGit(repoPath, "diff", range);
        String numstat = runGit(repoPath, "diff", "--numstat", range);

        List<DiffResponse.FileChangeStat> files = new ArrayList<>();
        int totalAdd = 0;
        int totalDel = 0;
        if (numstat != null && !numstat.isBlank()) {
            for (String line : numstat.split("\\R")) {
                String[] parts = line.split("\\t");
                if (parts.length >= 3) {
                    int add = "-".equals(parts[0]) ? 0 : parseIntSafe(parts[0]);
                    int del = "-".equals(parts[1]) ? 0 : parseIntSafe(parts[1]);
                    files.add(DiffResponse.FileChangeStat.builder()
                        .path(parts[2])
                        .additions(add)
                        .deletions(del)
                        .build());
                    totalAdd += add;
                    totalDel += del;
                }
            }
        }
        return DiffResult.builder()
            .diffContent(diffContent == null ? "" : diffContent)
            .files(files)
            .totalAdditions(totalAdd)
            .totalDeletions(totalDel)
            .build();
    }

    /**
     * Merges an approved agent branch into default branch under Redis distributed lock.
     * Automatically aborts on merge conflicts to keep the repository clean.
     */
    public String mergeBranch(Path repoPath, String baseBranch, String branchName, String commitMessage) {
        Path normalized = repoPath.toAbsolutePath().normalize();
        String base = (baseBranch == null || baseBranch.isBlank()) ? "main" : baseBranch;
        return distributedLock.executeWithLock(lockKey(normalized), Duration.ofSeconds(30), Duration.ofSeconds(35), () -> {
            runGit(normalized, "checkout", base);
            ProcessResult mergeRes = execGit(normalized,
                "-c", "user.name=AgentFlow Approver", "-c", "user.email=approver@agentflow.local",
                "merge", "--no-ff", branchName, "-m", commitMessage);
            if (mergeRes.exitCode != 0) {
                runGitQuiet(normalized, "merge", "--abort");
                throw new IllegalStateException("合并分支 " + branchName + " 到 " + base + " 发生冲突，已安全回滚: " + mergeRes.output);
            }
            String sha = runGit(normalized, "rev-parse", "HEAD").trim();
            log.info("[GitWorktree] Merged {} into {} -> {}", branchName, base, sha);
            return sha;
        });
    }

    /**
     * Checks whether {@code branchName} is already an ancestor of {@code baseBranch} (i.e. already merged).
     * Used for idempotent crash recovery of runs stuck in MERGING state.
     */
    public boolean isBranchMergedInto(Path repoPath, String baseBranch, String branchName) {
        Path normalized = repoPath.toAbsolutePath().normalize();
        String base = (baseBranch == null || baseBranch.isBlank()) ? "main" : baseBranch;
        return runGitQuiet(normalized, "merge-base", "--is-ancestor", branchName, base) == 0;
    }

    public String resolveBranchHeadSha(Path repoPath, String baseBranch) {
        Path normalized = repoPath.toAbsolutePath().normalize();
        String base = (baseBranch == null || baseBranch.isBlank()) ? "main" : baseBranch;
        ProcessResult res = execGit(normalized, "rev-parse", base);
        return res.exitCode == 0 ? res.output.trim() : "unknown";
    }

    public void removeWorktree(Path repoPath, String worktreePath) {
        if (worktreePath == null || worktreePath.isBlank()) {
            return;
        }
        Path normalizedRepo = repoPath.toAbsolutePath().normalize();
        distributedLock.executeWithLock(lockKey(normalizedRepo), Duration.ofSeconds(15), Duration.ofSeconds(25), () -> {
            runGitQuiet(normalizedRepo, "worktree", "remove", "--force", worktreePath);
            runGitQuiet(normalizedRepo, "worktree", "prune");
            return null;
        });
    }

    private String runGit(Path workDir, String... args) {
        ProcessResult res = execGit(workDir, args);
        if (res.exitCode != 0) {
            throw new IllegalStateException("Git 命令失败 (exit=" + res.exitCode + "): git "
                + String.join(" ", args) + " -> " + res.output);
        }
        return res.output;
    }

    private int runGitQuiet(Path workDir, String... args) {
        return execGit(workDir, args).exitCode;
    }

    private ProcessResult execGit(Path workDir, String... args) {
        List<String> cmd = new ArrayList<>();
        cmd.add("git");
        cmd.addAll(List.of(args));
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.directory(workDir.toFile());
        pb.redirectErrorStream(true);
        ScheduledFuture<?> timeoutTask = null;
        try {
            Process p = pb.start();
            AtomicBoolean timedOut = new AtomicBoolean(false);
            // Independent watchdog guarantees a silently hung git subprocess unblocks readLine() after 60s
            timeoutTask = gitWatchdog.schedule(() -> {
                if (p.isAlive()) {
                    timedOut.set(true);
                    p.descendants().forEach(ProcessHandle::destroyForcibly);
                    p.destroyForcibly();
                }
            }, 60, TimeUnit.SECONDS);

            StringBuilder out = new StringBuilder();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    out.append(line).append('\n');
                }
            }
            boolean finished = p.waitFor(5, TimeUnit.SECONDS);
            if (!finished || timedOut.get()) {
                p.descendants().forEach(ProcessHandle::destroyForcibly);
                p.destroyForcibly();
                return new ProcessResult(-1, "git command timeout");
            }
            return new ProcessResult(p.exitValue(), out.toString());
        } catch (Exception e) {
            return new ProcessResult(-1, e.getMessage());
        } finally {
            if (timeoutTask != null) {
                timeoutTask.cancel(false);
            }
        }
    }

    private static int parseIntSafe(String s) {
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private record ProcessResult(int exitCode, String output) {}
}
