export interface AuthSession {
  token: string;
  memberId: number;
  username: string;
  displayName: string;
  role: 'ADMIN' | 'MEMBER' | string;
  avatarColor: string;
}

export interface AfMember {
  id: number;
  username: string;
  displayName: string;
  role: string;
  avatarColor: string;
}

export interface AfProject {
  id: number;
  name: string;
  description?: string;
  repoPath: string;
  defaultBranch: string;
  sandboxImage: string;
  maxConcurrentRuns: number;
  dailyTokenLimit: number;
}

export interface ProjectStats {
  projectId: number;
  todayTokens: number;
  dailyTokenLimit: number;
  runningCount: number;
  maxConcurrentRuns: number;
  executionMode: string;
  apiKeyConfigured: boolean;
}

export type TaskStatus =
  | 'SCHEDULED'
  | 'PENDING_DEPS'
  | 'QUEUED'
  | 'RUNNING'
  | 'WAITING_APPROVAL'
  | 'SUCCEEDED'
  | 'FAILED'
  | 'CANCELLED';

export interface AfScheduleTask {
  id: number;
  projectId: number;
  creatorId: number;
  title: string;
  prompt: string;
  scheduleType?: 'ONCE' | 'CRON' | string;
  cronExpr?: string | null;
  scheduledAt: string;
  endAt: string;
  dependsOnJson: string | null;
  status: TaskStatus;
  currentRunId: number | null;
  maxBudgetTokens: number;
  version: number;
  createdAt: string;
  updatedAt: string;
}

export interface AfRun {
  id: number;
  taskId: number;
  projectId: number;
  attemptNo: number;
  maxAttempts?: number;
  nextRetryAt?: string | null;
  status: string;
  branchName: string | null;
  worktreePath: string | null;
  containerId: string | null;
  claudeSessionId: string | null;
  summaryOutput: string | null;
  reviewComment: string | null;
  leaseToken: number;
  leaseOwner: string | null;
  leaseUntil: string | null;
  startedAt: string | null;
  finishedAt: string | null;
}

export interface AfAgentEvent {
  id: number;
  projectId: number;
  taskId: number;
  runId: number | null;
  seq: number;
  eventType: string;
  payloadJson?: string;
  payload?: Record<string, unknown>;
  createdAt: string;
}

export interface DiffFileStat {
  path: string;
  additions: number;
  deletions: number;
}

export interface DiffResponse {
  runId: number;
  taskId: number;
  branchName: string;
  status: string;
  summaryOutput: string;
  diffContent: string;
  files: DiffFileStat[];
  totalAdditions: number;
  totalDeletions: number;
}

export interface ClusterWorkerInfo {
  group: string;
  workerId: string;
  host: string;
  port: number;
  address: string;
}

export interface ClusterOverview {
  controlWorkers: ClusterWorkerInfo[];
  codingWorkers: ClusterWorkerInfo[];
  schedJobs: Array<{
    jobId: number;
    workerGroup: string;
    jobName: string;
    jobStatus: number;
    triggerType: number;
    triggerValue: string;
    collisionStrategy: number;
  }>;
  instanceStats: Array<{
    jobId: number;
    totalInstances: number;
    eventDrivenCount: number;
    finishedCount: number;
    runningCount: number;
  }>;
  workerDistribution: Array<{
    workerId: string;
    runCount: number;
    succeededCount: number;
    waitingApprovalCount: number;
    runningCount: number;
  }>;
  runSummary: {
    totalRuns: number;
    runningRuns: number;
    waitingApprovalRuns: number;
    succeededRuns: number;
    failedRuns: number;
    recoveredRuns: number;
  };
  metrics: Record<string, number>;
}

export function parseDependsOn(json: string | null): number[] {
  if (!json) return [];
  try {
    const arr = JSON.parse(json);
    return Array.isArray(arr) ? arr.map(Number) : [];
  } catch {
    return [];
  }
}
