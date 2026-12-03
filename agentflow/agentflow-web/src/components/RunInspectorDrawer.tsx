import { useEffect, useState } from 'react';
import {
  X,
  Terminal,
  GitPullRequest,
  CheckCircle2,
  RotateCcw,
  StopCircle,
  Cpu,
  GitBranch,
  KeyRound,
  Wrench,
  Brain,
  AlertTriangle,
  Lock,
  Edit3,
  Trash2,
} from 'lucide-react';
import { api } from '../api';
import type { AfAgentEvent, AfRun, AfScheduleTask, AuthSession, DiffResponse } from '../types';
import { DiffViewer } from './DiffViewer';

interface Props {
  task: AfScheduleTask;
  session: AuthSession;
  liveEvents: AfAgentEvent[];
  onClose: () => void;
  onRefresh: () => void;
  onEditTask: (task: AfScheduleTask) => void;
  onDeleteTask: (task: AfScheduleTask) => void;
}

export function RunInspectorDrawer({
  task,
  session,
  liveEvents,
  onClose,
  onRefresh,
  onEditTask,
  onDeleteTask,
}: Props) {
  const [tab, setTab] = useState<'console' | 'diff'>(
    task.status === 'WAITING_APPROVAL' ? 'diff' : 'console',
  );
  const [run, setRun] = useState<AfRun | null>(null);
  const [events, setEvents] = useState<AfAgentEvent[]>([]);
  const [diff, setDiff] = useState<DiffResponse | null>(null);
  const [comment, setComment] = useState('');
  const [busy, setBusy] = useState(false);
  const [feedback, setFeedback] = useState<{ type: 'ok' | 'err'; text: string } | null>(null);

  const runId = task.currentRunId;
  const isAdmin = session.role === 'ADMIN';

  const loadRunDetail = async () => {
    if (!runId) return;
    try {
      const [r, evs] = await Promise.all([api.getRun(runId), api.getRunEvents(runId)]);
      setRun(r);
      setEvents(evs);
      if (['WAITING_APPROVAL', 'SUCCEEDED', 'CHANGES_REQUESTED'].includes(r.status)) {
        const d = await api.getRunDiff(runId);
        setDiff(d);
      }
    } catch (e) {
      console.error(e);
    }
  };

  useEffect(() => {
    loadRunDetail();
  }, [runId, task.status]);

  useEffect(() => {
    if (!runId) return;
    const matching = liveEvents.filter((e) => e.runId === runId);
    if (matching.length === 0) return;
    setEvents((prev) => {
      const seen = new Set(prev.map((x) => x.id));
      const merged = [...prev];
      for (const item of matching) {
        if (!seen.has(item.id)) {
          merged.push(item);
          seen.add(item.id);
        }
      }
      return merged;
    });
    if (matching.some((m) => m.eventType === 'DIFF_READY' || m.eventType === 'STATUS')) {
      loadRunDetail();
    }
  }, [liveEvents, runId]);

  const parsePayload = (ev: AfAgentEvent): Record<string, unknown> => {
    if (ev.payload) return ev.payload;
    if (ev.payloadJson) {
      try {
        return JSON.parse(ev.payloadJson);
      } catch {
        return { message: ev.payloadJson };
      }
    }
    return {};
  };

  const handleApprove = async () => {
    if (!runId) return;
    setBusy(true);
    setFeedback(null);
    try {
      const res = await api.approveRun(runId, comment || 'LGTM, approved & merged.');
      setFeedback({
        type: 'ok',
        text: `已合并至主分支 (commit ${String(res.mergeCommitSha ?? '').slice(0, 7)})，解锁下游任务 ${String(res.unlockedDownstreamTasks ?? 0)} 个`,
      });
      await loadRunDetail();
      onRefresh();
    } catch (e) {
      setFeedback({ type: 'err', text: e instanceof Error ? e.message : '审批失败' });
    } finally {
      setBusy(false);
    }
  };

  const handleReject = async () => {
    if (!runId) return;
    if (!comment.trim()) {
      setFeedback({ type: 'err', text: '打回修改时请填写具体评审意见，方便 Agent 原分支续改' });
      return;
    }
    setBusy(true);
    setFeedback(null);
    try {
      await api.rejectRun(runId, comment);
      setFeedback({ type: 'ok', text: '已打回并携带 session_id 重新入队续改！' });
      setComment('');
      setTab('console');
      onRefresh();
    } catch (e) {
      setFeedback({ type: 'err', text: e instanceof Error ? e.message : '打回失败' });
    } finally {
      setBusy(false);
    }
  };

  const handleCancel = async () => {
    if (!runId) return;
    setBusy(true);
    try {
      await api.cancelRun(runId);
      setFeedback({ type: 'ok', text: '已通过 Redis Pub/Sub 跨进程广播强杀信令，终止 Worker 容器/进程' });
      await loadRunDetail();
      onRefresh();
    } catch (e) {
      setFeedback({ type: 'err', text: e instanceof Error ? e.message : '取消失败' });
    } finally {
      setBusy(false);
    }
  };

  return (
    <div className="fixed inset-0 z-50 bg-slate-900/45 backdrop-blur-xs flex justify-end">
      <div className="w-full max-w-3xl bg-white border-l border-slate-200 h-full flex flex-col shadow-2xl">
        {/* Header */}
        <div className="px-6 py-4 border-b border-slate-200 flex items-start justify-between gap-4 bg-slate-50/70">
          <div className="min-w-0">
            <div className="flex flex-wrap items-center gap-2">
              <span className="text-xs font-mono px-2 py-0.5 rounded-md bg-slate-200 text-slate-700 font-semibold">
                Task #{task.id} · v{task.version}
              </span>
              {runId && (
                <span className="text-xs font-mono px-2 py-0.5 rounded-md bg-indigo-100 text-indigo-700 font-semibold">
                  Run #{runId}
                </span>
              )}
              <span className="text-xs font-semibold px-2 py-0.5 rounded-md bg-amber-100 text-amber-800">
                {run?.status ?? task.status}
              </span>
            </div>
            <h2 className="text-base font-bold text-slate-900 mt-1.5 truncate">{task.title}</h2>
            <p className="text-xs text-slate-500 mt-0.5 line-clamp-2">{task.prompt}</p>
          </div>
          <div className="flex items-center gap-1 shrink-0">
            <button
              onClick={() => onEditTask(task)}
              title="编辑排期（乐观锁）"
              className="p-1.5 rounded-lg text-slate-500 hover:bg-slate-200/70 hover:text-slate-800"
            >
              <Edit3 className="h-4 w-4" />
            </button>
            <button
              onClick={() => {
                onDeleteTask(task);
                onClose();
              }}
              title="删除任务"
              className="p-1.5 rounded-lg text-slate-500 hover:bg-rose-100 hover:text-rose-600"
            >
              <Trash2 className="h-4 w-4" />
            </button>
            <button onClick={onClose} className="p-1.5 rounded-lg text-slate-400 hover:text-slate-700">
              <X className="h-5 w-5" />
            </button>
          </div>
        </div>

        {/* Distributed Lease & Isolation Telemetry */}
        {run && (
          <div className="px-6 py-2.5 bg-slate-900 text-slate-300 flex flex-wrap gap-x-5 gap-y-1.5 text-xs font-mono">
            <span className="flex items-center gap-1.5">
              <GitBranch className="h-3.5 w-3.5 text-emerald-400" />
              {run.branchName || '待分配分支'}
            </span>
            <span className="flex items-center gap-1.5">
              <KeyRound className="h-3.5 w-3.5 text-indigo-400" />
              FencingToken={run.leaseToken} (attempt {run.attemptNo}/{run.maxAttempts ?? 3})
            </span>
            <span className="flex items-center gap-1.5 truncate max-w-[240px]">
              <Cpu className="h-3.5 w-3.5 text-sky-400" />
              {run.leaseOwner || 'unassigned'}
            </span>
            {run.claudeSessionId && (
              <span className="text-slate-400 truncate max-w-[180px]">
                sess={run.claudeSessionId.slice(0, 12)}
              </span>
            )}
          </div>
        )}

        {/* Tabs */}
        <div className="px-6 pt-3 border-b border-slate-200 flex items-center justify-between bg-white">
          <div className="flex gap-5">
            <button
              onClick={() => setTab('console')}
              className={`pb-2.5 text-sm font-semibold border-b-2 flex items-center gap-1.5 transition ${
                tab === 'console'
                  ? 'border-indigo-600 text-indigo-600'
                  : 'border-transparent text-slate-500 hover:text-slate-800'
              }`}
            >
              <Terminal className="h-4 w-4" />
              <span>实时 Agent 轨迹流 ({events.length})</span>
            </button>
            <button
              onClick={() => setTab('diff')}
              className={`pb-2.5 text-sm font-semibold border-b-2 flex items-center gap-1.5 transition ${
                tab === 'diff'
                  ? 'border-amber-500 text-amber-600'
                  : 'border-transparent text-slate-500 hover:text-slate-800'
              }`}
            >
              <GitPullRequest className="h-4 w-4" />
              <span>代码审查与 HITL 审批</span>
            </button>
          </div>
          {run && (run.status === 'RUNNING' || run.status === 'READY') && (
            <button
              onClick={handleCancel}
              disabled={busy}
              className="mb-2 px-3 py-1 rounded-lg text-xs font-medium bg-rose-50 text-rose-700 border border-rose-200 hover:bg-rose-100 flex items-center gap-1"
            >
              <StopCircle className="h-3.5 w-3.5" />
              跨进程强杀容器
            </button>
          )}
        </div>

        {/* Body */}
        <div className="flex-1 overflow-y-auto p-6 space-y-4 bg-slate-50/40">
          {feedback && (
            <div
              className={`rounded-xl px-4 py-2.5 text-xs border font-medium ${
                feedback.type === 'ok'
                  ? 'border-emerald-200 bg-emerald-50 text-emerald-800'
                  : 'border-rose-200 bg-rose-50 text-rose-700'
              }`}
            >
              {feedback.text}
            </div>
          )}

          {!runId ? (
            <div className="rounded-2xl border border-slate-200 bg-white p-8 text-center text-sm text-slate-500">
              该任务尚未触发执行，可在课程表卡片上点击「▶」立即触发或等待预约时间到达。
            </div>
          ) : tab === 'console' ? (
            <div className="space-y-2.5">
              {events.length === 0 ? (
                <div className="text-xs text-slate-400 text-center py-8">等待 Worker 推送结构化事件...</div>
              ) : (
                events.map((ev) => {
                  const p = parsePayload(ev);
                  const isTool = ev.eventType === 'TOOL_USE';
                  const isThink = ev.eventType === 'THINKING';
                  const isErr = ev.eventType === 'ERROR';
                  return (
                    <div
                      key={ev.id}
                      className={`rounded-xl border p-3 text-xs ${
                        isErr
                          ? 'border-rose-200 bg-rose-50/80'
                          : isTool
                          ? 'border-sky-200 bg-sky-50/60'
                          : isThink
                          ? 'border-indigo-200 bg-indigo-50/50'
                          : 'border-slate-200 bg-white'
                      }`}
                    >
                      <div className="flex items-center justify-between mb-1">
                        <span className="font-mono font-semibold flex items-center gap-1.5 text-slate-800">
                          {isTool && <Wrench className="h-3.5 w-3.5 text-sky-600" />}
                          {isThink && <Brain className="h-3.5 w-3.5 text-indigo-600" />}
                          {isErr && <AlertTriangle className="h-3.5 w-3.5 text-rose-600" />}
                          <span>{ev.eventType}</span>
                          {Boolean(p.tool) && (
                            <span className="px-1.5 py-0.5 rounded bg-sky-100 text-sky-700">
                              {String(p.tool)}
                            </span>
                          )}
                        </span>
                        <span className="text-[11px] text-slate-400 font-mono">#{ev.seq}</span>
                      </div>
                      <div className="text-slate-700 whitespace-pre-wrap break-words font-mono leading-relaxed">
                        {String(p.message ?? p.text ?? p.output ?? p.input ?? JSON.stringify(p))}
                      </div>
                    </div>
                  );
                })
              )}
            </div>
          ) : (
            <div className="space-y-4">
              {run?.summaryOutput && (
                <div className="rounded-xl border border-indigo-200 bg-indigo-50/70 p-4 text-xs text-slate-800 leading-relaxed">
                  <div className="font-bold text-indigo-700 mb-1">Agent 执行摘要</div>
                  <div className="whitespace-pre-wrap">{run.summaryOutput}</div>
                </div>
              )}

              {diff ? (
                <DiffViewer
                  diffContent={diff.diffContent}
                  files={diff.files}
                  totalAdditions={diff.totalAdditions}
                  totalDeletions={diff.totalDeletions}
                />
              ) : (
                <div className="text-xs text-slate-400 text-center py-8">
                  任务执行完成后将自动提取独立分支的 Git Diff 供人工审查。
                </div>
              )}

              {run?.status === 'WAITING_APPROVAL' && (
                <div className="rounded-2xl border border-amber-200 bg-amber-50/70 p-4 space-y-3">
                  <div className="flex items-center justify-between">
                    <div className="text-xs font-bold text-amber-900">
                      人工审批门禁（当前用户：{session.displayName} · {session.role}）
                    </div>
                    {!isAdmin && (
                      <span className="text-[11px] px-2 py-0.5 rounded-full bg-slate-200 text-slate-600 flex items-center gap-1">
                        <Lock className="h-3 w-3" />
                        仅 ADMIN 可合并主分支
                      </span>
                    )}
                  </div>
                  <textarea
                    rows={2}
                    value={comment}
                    onChange={(e) => setComment(e.target.value)}
                    placeholder="填写审批备注（如打回修改，请写明具体修改要求，Agent 将基于原 session_id 续改）..."
                    className="w-full rounded-xl border border-amber-300 bg-white px-3 py-2 text-xs text-slate-900 focus:border-amber-500 focus:outline-none"
                  />
                  <div className="flex flex-wrap gap-2">
                    <button
                      onClick={handleApprove}
                      disabled={busy || !isAdmin}
                      title={!isAdmin ? '普通成员无合并权限，请切换 Alice (ADMIN) 账号审批' : ''}
                      className="px-4 py-2 rounded-xl text-xs font-semibold bg-emerald-600 hover:bg-emerald-700 text-white flex items-center gap-1.5 disabled:opacity-45 disabled:cursor-not-allowed shadow-xs"
                    >
                      <CheckCircle2 className="h-4 w-4" />
                      批准并合并至主分支
                    </button>
                    <button
                      onClick={handleReject}
                      disabled={busy}
                      className="px-4 py-2 rounded-xl text-xs font-semibold bg-amber-600 hover:bg-amber-700 text-white flex items-center gap-1.5 disabled:opacity-50 shadow-xs"
                    >
                      <RotateCcw className="h-4 w-4" />
                      打回修改（--resume 续跑）
                    </button>
                  </div>
                </div>
              )}
            </div>
          )}
        </div>
      </div>
    </div>
  );
}
