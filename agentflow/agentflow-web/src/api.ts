import type {
  AfAgentEvent,
  AfMember,
  AfProject,
  AfRun,
  AfScheduleTask,
  AuthSession,
  ClusterOverview,
  DiffResponse,
  ProjectStats,
} from './types';

interface ApiEnvelope<T> {
  code: number;
  message: string;
  data: T;
}

const TOKEN_STORAGE_KEY = 'agentflow_auth_session';

export function loadStoredSession(): AuthSession | null {
  try {
    const raw = localStorage.getItem(TOKEN_STORAGE_KEY);
    return raw ? (JSON.parse(raw) as AuthSession) : null;
  } catch {
    return null;
  }
}

export function saveStoredSession(session: AuthSession | null) {
  if (session) {
    localStorage.setItem(TOKEN_STORAGE_KEY, JSON.stringify(session));
  } else {
    localStorage.removeItem(TOKEN_STORAGE_KEY);
  }
}

async function request<T>(url: string, options?: RequestInit): Promise<T> {
  const session = loadStoredSession();
  const authHeader: Record<string, string> = session?.token
    ? { Authorization: `Bearer ${session.token}` }
    : {};

  const res = await fetch(url, {
    headers: {
      'Content-Type': 'application/json',
      ...authHeader,
      ...(options?.headers || {}),
    },
    ...options,
  });

  if (res.status === 401) {
    saveStoredSession(null);
    throw new Error('登录已失效，请重新登录');
  }

  const body = (await res.json()) as ApiEnvelope<T>;
  if (!res.ok || body.code !== 0) {
    throw new Error(body.message || `HTTP ${res.status}`);
  }
  return body.data;
}

export const api = {
  login: (username: string, password: string) =>
    request<AuthSession>('/api/v1/auth/login', {
      method: 'POST',
      body: JSON.stringify({ username, password }),
    }),
  getMembers: () => request<AfMember[]>('/api/v1/members'),
  getProjects: () => request<AfProject[]>('/api/v1/projects'),
  initDemoProject: () => request<AfProject>('/api/v1/projects/init-demo', { method: 'POST' }),
  createProject: (payload: Partial<AfProject>) =>
    request<AfProject>('/api/v1/projects', { method: 'POST', body: JSON.stringify(payload) }),
  getProjectStats: (projectId: number) => request<ProjectStats>(`/api/v1/projects/${projectId}/stats`),
  getClusterOverview: () => request<ClusterOverview>('/api/v1/cluster/overview'),

  getTasks: (projectId: number) => request<AfScheduleTask[]>(`/api/v1/projects/${projectId}/tasks`),
  createTask: (
    projectId: number,
    payload: {
      title: string;
      prompt: string;
      scheduleType: string;
      cronExpr?: string;
      scheduledAt: string;
      endAt: string;
      dependsOnTaskIds: number[];
      maxBudgetTokens: number;
    },
  ) =>
    request<AfScheduleTask>(`/api/v1/projects/${projectId}/tasks`, {
      method: 'POST',
      body: JSON.stringify(payload),
    }),
  updateTask: (
    taskId: number,
    payload: {
      version: number;
      title?: string;
      prompt?: string;
      scheduleType?: string;
      cronExpr?: string;
      scheduledAt?: string;
      endAt?: string;
      dependsOnTaskIds?: number[];
      maxBudgetTokens?: number;
    },
  ) =>
    request<AfScheduleTask>(`/api/v1/tasks/${taskId}`, {
      method: 'PATCH',
      body: JSON.stringify(payload),
    }),
  triggerTaskNow: (taskId: number) =>
    request<AfRun>(`/api/v1/tasks/${taskId}/trigger-now`, { method: 'POST' }),
  deleteTask: (taskId: number) =>
    request<void>(`/api/v1/tasks/${taskId}`, { method: 'DELETE' }),

  getProjectRuns: (projectId: number) => request<AfRun[]>(`/api/v1/projects/${projectId}/runs`),
  getRun: (runId: number) => request<AfRun>(`/api/v1/runs/${runId}`),
  getRunEvents: (runId: number) => request<AfAgentEvent[]>(`/api/v1/runs/${runId}/events`),
  getRunDiff: (runId: number) => request<DiffResponse>(`/api/v1/runs/${runId}/diff`),
  approveRun: (runId: number, comment: string) =>
    request<Record<string, unknown>>(`/api/v1/runs/${runId}/approve`, {
      method: 'POST',
      body: JSON.stringify({ comment }),
    }),
  rejectRun: (runId: number, comment: string) =>
    request<AfRun>(`/api/v1/runs/${runId}/reject`, {
      method: 'POST',
      body: JSON.stringify({ comment }),
    }),
  cancelRun: (runId: number) =>
    request<void>(`/api/v1/runs/${runId}/cancel`, { method: 'POST' }),
};
