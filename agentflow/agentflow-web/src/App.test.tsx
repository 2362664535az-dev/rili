import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen, fireEvent, waitFor } from '@testing-library/react';
import '@testing-library/jest-dom';
import App from './App';
import { DiffViewer } from './components/DiffViewer';

class MockEventSource {
  onopen: (() => void) | null = null;
  onerror: (() => void) | null = null;
  addEventListener = vi.fn();
  close = vi.fn();
  constructor() {
    setTimeout(() => this.onopen && this.onopen(), 0);
  }
}

describe('AgentFlow v1.1 Timetable, Login, RBAC & Cluster Monitor UI', () => {
  beforeEach(() => {
    localStorage.clear();
    vi.stubGlobal('EventSource', MockEventSource);

    const today = new Date();
    const pad = (n: number) => String(n).padStart(2, '0');
    const datePrefix = `${today.getFullYear()}-${pad(today.getMonth() + 1)}-${pad(today.getDate())}`;
    const start1 = `${datePrefix}T10:00:00`;
    const end1 = `${datePrefix}T11:30:00`;
    const start2 = `${datePrefix}T10:30:00`;
    const end2 = `${datePrefix}T12:00:00`;

    vi.stubGlobal(
      'fetch',
      vi.fn(async (input: RequestInfo | URL) => {
        const url = String(input);
        if (url.includes('/auth/login')) {
          return new Response(
            JSON.stringify({
              code: 0,
              message: 'ok',
              data: {
                token: 'mock-jwt-token',
                memberId: 1,
                username: 'alice',
                displayName: 'Alice (实验室组长)',
                role: 'ADMIN',
                avatarColor: '#6366F1',
              },
            }),
            { status: 200 },
          );
        }
        if (url.includes('/members')) {
          return new Response(
            JSON.stringify({
              code: 0,
              message: 'ok',
              data: [
                { id: 1, username: 'alice', displayName: 'Alice (实验室组长)', role: 'ADMIN', avatarColor: '#6366F1' },
                { id: 2, username: 'bob', displayName: 'Bob (算法研发)', role: 'MEMBER', avatarColor: '#10B981' },
              ],
            }),
            { status: 200 },
          );
        }
        if (url.includes('/projects/1/stats')) {
          return new Response(
            JSON.stringify({
              code: 0,
              message: 'ok',
              data: {
                projectId: 1,
                todayTokens: 45000,
                dailyTokenLimit: 2000000,
                runningCount: 1,
                maxConcurrentRuns: 3,
                executionMode: 'LOCAL_CLAUDE',
                apiKeyConfigured: true,
              },
            }),
            { status: 200 },
          );
        }
        if (url.includes('/cluster/overview')) {
          return new Response(
            JSON.stringify({
              code: 0,
              message: 'ok',
              data: {
                controlWorkers: [{ group: 'agentflow-control', workerId: 'ctrl-1', host: '127.0.0.1', port: 8082, address: '127.0.0.1:8082' }],
                codingWorkers: [
                  { group: 'agentflow-coding', workerId: 'code-1', host: '127.0.0.1', port: 8081, address: '127.0.0.1:8081' },
                  { group: 'agentflow-coding', workerId: 'code-2', host: '127.0.0.1', port: 8083, address: '127.0.0.1:8083' },
                ],
                schedJobs: [{ jobId: 2001000000000000002, workerGroup: 'agentflow-coding', jobName: 'agentflow-coding-dispatch-job', jobStatus: 1, triggerType: 5, triggerValue: '30', collisionStrategy: 1 }],
                instanceStats: [{ jobId: 2001000000000000002, totalInstances: 15, eventDrivenCount: 12, finishedCount: 15, runningCount: 0 }],
                workerDistribution: [{ workerId: 'coding-worker:8081', runCount: 8, succeededCount: 8, waitingApprovalCount: 0, runningCount: 0 }],
                runSummary: { totalRuns: 10, runningRuns: 0, waitingApprovalRuns: 1, succeededRuns: 8, failedRuns: 1, recoveredRuns: 2 },
                metrics: { activeSandboxes: 0 },
              },
            }),
            { status: 200 },
          );
        }
        if (url.includes('/projects/1/tasks')) {
          return new Response(
            JSON.stringify({
              code: 0,
              message: 'ok',
              data: [
                {
                  id: 1,
                  projectId: 1,
                  creatorId: 1,
                  title: '新增 median 中位数指标',
                  prompt: 'implement median',
                  scheduleType: 'ONCE',
                  scheduledAt: start1,
                  endAt: end1,
                  dependsOnJson: '[]',
                  status: 'WAITING_APPROVAL',
                  currentRunId: 1,
                  maxBudgetTokens: 200000,
                  version: 1,
                  createdAt: start1,
                  updatedAt: start1,
                },
                {
                  id: 2,
                  projectId: 1,
                  creatorId: 2,
                  title: '每周自动基准回归',
                  prompt: 'benchmark',
                  scheduleType: 'CRON',
                  cronExpr: '0 0 18 * * 5',
                  scheduledAt: start2,
                  endAt: end2,
                  dependsOnJson: '[1]',
                  status: 'PENDING_DEPS',
                  currentRunId: null,
                  maxBudgetTokens: 200000,
                  version: 0,
                  createdAt: start2,
                  updatedAt: start2,
                },
              ],
            }),
            { status: 200 },
          );
        }
        if (url.includes('/projects')) {
          return new Response(
            JSON.stringify({
              code: 0,
              message: 'ok',
              data: [
                {
                  id: 1,
                  name: 'Lab-Metrics-Demo',
                  repoPath: 'D:/rilixiangmu01/demo-lab-repo',
                  defaultBranch: 'main',
                  sandboxImage: 'agentflow-sandbox:latest',
                  maxConcurrentRuns: 3,
                  dailyTokenLimit: 2000000,
                },
              ],
            }),
            { status: 200 },
          );
        }
        if (url.includes('/runs/1/events')) {
          return new Response(JSON.stringify({ code: 0, message: 'ok', data: [] }), { status: 200 });
        }
        if (url.includes('/runs/1/diff')) {
          return new Response(
            JSON.stringify({
              code: 0,
              message: 'ok',
              data: {
                runId: 1,
                taskId: 1,
                branchName: 'agent/task-1-run-1',
                status: 'WAITING_APPROVAL',
                summaryOutput: '全部通过',
                diffContent: '+def median(values): pass',
                files: [{ path: 'src/metrics.py', additions: 10, deletions: 0 }],
                totalAdditions: 10,
                totalDeletions: 0,
              },
            }),
            { status: 200 },
          );
        }
        if (url.includes('/runs/1')) {
          return new Response(
            JSON.stringify({
              code: 0,
              message: 'ok',
              data: {
                id: 1,
                taskId: 1,
                projectId: 1,
                attemptNo: 1,
                maxAttempts: 3,
                status: 'WAITING_APPROVAL',
                branchName: 'agent/task-1-run-1',
                leaseToken: 1,
                leaseOwner: 'coding-worker:8081',
                summaryOutput: '全部通过',
              },
            }),
            { status: 200 },
          );
        }
        return new Response(JSON.stringify({ code: 0, message: 'ok', data: {} }), { status: 200 });
      }),
    );
  });

  it('shows LoginPage when unauthenticated and logs in into Timetable view', async () => {
    render(<App />);
    expect(screen.getByText('欢迎回来')).toBeInTheDocument();
    expect(screen.getByText('登录进入排期看板')).toBeInTheDocument();

    fireEvent.click(screen.getByText('登录进入排期看板'));

    await waitFor(() => {
      expect(screen.getByText('课程表式排期日历')).toBeInTheDocument();
      expect(screen.getByText(/#1 新增 median 中位数指标/)).toBeInTheDocument();
      expect(screen.getByText(/#2 每周自动基准回归/)).toBeInTheDocument();
    });

    // Switch to Disjob Cluster Monitor tab
    fireEvent.click(screen.getByText('Disjob 集群监控'));
    await waitFor(() => {
      expect(screen.getByText('Disjob 异构 Worker 注册拓扑（Redis Registry）')).toBeInTheDocument();
      expect(screen.getByText('127.0.0.1:8081')).toBeInTheDocument();
      expect(screen.getByText('127.0.0.1:8083')).toBeInTheDocument();
    });
  });

  it('enforces RBAC UI disable on approve button for MEMBER role', async () => {
    localStorage.setItem(
      'agentflow_auth_session',
      JSON.stringify({
        token: 'bob-jwt',
        memberId: 2,
        username: 'bob',
        displayName: 'Bob (算法研发)',
        role: 'MEMBER',
        avatarColor: '#10B981',
      }),
    );

    render(<App />);
    await waitFor(() => {
      expect(screen.getByText(/#1 新增 median 中位数指标/)).toBeInTheDocument();
    });

    fireEvent.click(screen.getByText(/#1 新增 median 中位数指标/));
    await waitFor(() => {
      expect(screen.getByText('仅 ADMIN 可合并主分支')).toBeInTheDocument();
      expect(screen.getByText('批准并合并至主分支').closest('button')).toBeDisabled();
    });
  });

  it('renders unified diff stats cleanly in DiffViewer', () => {
    render(
      <DiffViewer
        diffContent={'@@ -1,2 +1,4 @@\n+def median(values):\n-old_line'}
        files={[{ path: 'src/metrics.py', additions: 12, deletions: 1 }]}
        totalAdditions={12}
        totalDeletions={1}
      />,
    );
    expect(screen.getByText('变更文件：1 个')).toBeInTheDocument();
    expect(screen.getByText('+def median(values):')).toBeInTheDocument();
  });
});
