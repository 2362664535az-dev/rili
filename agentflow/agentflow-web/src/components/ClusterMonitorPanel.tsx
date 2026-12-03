import { useEffect, useState } from 'react';
import { Server, Cpu, Activity, RefreshCw, ShieldAlert, CheckCircle2, Zap } from 'lucide-react';
import { api } from '../api';
import type { ClusterOverview } from '../types';

export function ClusterMonitorPanel() {
  const [data, setData] = useState<ClusterOverview | null>(null);
  const [loading, setLoading] = useState(true);

  const refresh = async () => {
    setLoading(true);
    try {
      const res = await api.getClusterOverview();
      setData(res);
    } catch (e) {
      console.error(e);
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    refresh();
    const timer = setInterval(refresh, 8000);
    return () => clearInterval(timer);
  }, []);

  if (!data) {
    return (
      <div className="rounded-2xl border border-slate-200 bg-white p-10 text-center text-sm text-slate-500">
        {loading ? '正在从 Disjob Redis 注册中心加载实时集群拓扑...' : '暂无集群监控数据'}
      </div>
    );
  }

  const maxRuns = Math.max(1, ...data.workerDistribution.map((w) => w.runCount));

  return (
    <div className="space-y-5">
      {/* Top KPI Summary Cards */}
      <div className="grid grid-cols-2 lg:grid-cols-5 gap-3">
        <div className="rounded-2xl border border-slate-200 bg-white p-4">
          <div className="text-xs text-slate-500 flex items-center gap-1.5">
            <Server className="h-3.5 w-3.5 text-indigo-500" />
            在线 Disjob Workers
          </div>
          <div className="text-2xl font-bold text-slate-900 mt-1">
            {data.controlWorkers.length + data.codingWorkers.length}
            <span className="text-xs font-normal text-slate-400 ml-1.5">
              ({data.controlWorkers.length} Control / {data.codingWorkers.length} Coding)
            </span>
          </div>
        </div>

        <div className="rounded-2xl border border-slate-200 bg-white p-4">
          <div className="text-xs text-slate-500 flex items-center gap-1.5">
            <Activity className="h-3.5 w-3.5 text-sky-500" />
            累计执行 Run 总数
          </div>
          <div className="text-2xl font-bold text-slate-900 mt-1">{data.runSummary.totalRuns}</div>
        </div>

        <div className="rounded-2xl border border-slate-200 bg-white p-4">
          <div className="text-xs text-slate-500 flex items-center gap-1.5">
            <CheckCircle2 className="h-3.5 w-3.5 text-emerald-500" />
            已审批合并 / 待审批
          </div>
          <div className="text-2xl font-bold text-emerald-600 mt-1">
            {data.runSummary.succeededRuns}
            <span className="text-base font-semibold text-amber-500 ml-1.5">
              / {data.runSummary.waitingApprovalRuns}
            </span>
          </div>
        </div>

        <div className="rounded-2xl border border-slate-200 bg-white p-4">
          <div className="text-xs text-slate-500 flex items-center gap-1.5">
            <Zap className="h-3.5 w-3.5 text-violet-500" />
            故障租约自动接管
          </div>
          <div className="text-2xl font-bold text-violet-600 mt-1">{data.runSummary.recoveredRuns}</div>
        </div>

        <div className="rounded-2xl border border-slate-200 bg-white p-4">
          <div className="text-xs text-slate-500 flex items-center gap-1.5">
            <ShieldAlert className="h-3.5 w-3.5 text-rose-500" />
            熔断 / 失败拦截
          </div>
          <div className="text-2xl font-bold text-rose-600 mt-1">{data.runSummary.failedRuns}</div>
        </div>
      </div>

      {/* Live Registered Worker Groups */}
      <div className="grid grid-cols-1 lg:grid-cols-2 gap-4">
        <div className="rounded-2xl border border-slate-200 bg-white p-5">
          <div className="flex items-center justify-between mb-3">
            <h3 className="text-sm font-bold text-slate-800 flex items-center gap-2">
              <Cpu className="h-4 w-4 text-indigo-600" />
              <span>Disjob 异构 Worker 注册拓扑（Redis Registry）</span>
            </h3>
            <button
              onClick={refresh}
              className="text-xs text-slate-500 hover:text-indigo-600 flex items-center gap-1"
            >
              <RefreshCw className="h-3.5 w-3.5" />
              刷新
            </button>
          </div>

          <div className="space-y-4">
            <div>
              <div className="text-xs font-semibold text-slate-500 mb-2">
                agentflow-coding 分组（重负载沙箱并发分片组）
              </div>
              <div className="space-y-2">
                {data.codingWorkers.length === 0 ? (
                  <div className="text-xs text-rose-500 bg-rose-50 rounded-lg px-3 py-2">
                    暂无在线 coding-worker
                  </div>
                ) : (
                  data.codingWorkers.map((w) => (
                    <div
                      key={w.workerId}
                      className="rounded-xl border border-emerald-200 bg-emerald-50/50 px-3.5 py-2.5 flex items-center justify-between text-xs"
                    >
                      <div className="flex items-center gap-2">
                        <span className="h-2.5 w-2.5 rounded-full bg-emerald-500 animate-pulse" />
                        <span className="font-mono font-semibold text-slate-800">{w.address}</span>
                      </div>
                      <span className="font-mono text-[11px] text-slate-500">
                        id:{w.workerId.slice(0, 10)}
                      </span>
                    </div>
                  ))
                )}
              </div>
            </div>

            <div>
              <div className="text-xs font-semibold text-slate-500 mb-2">
                agentflow-control 分组（控制面巡检 & 租约/容器回收组）
              </div>
              <div className="space-y-2">
                {data.controlWorkers.length === 0 ? (
                  <div className="text-xs text-rose-500 bg-rose-50 rounded-lg px-3 py-2">
                    暂无在线 control-worker
                  </div>
                ) : (
                  data.controlWorkers.map((w) => (
                    <div
                      key={w.workerId}
                      className="rounded-xl border border-sky-200 bg-sky-50/50 px-3.5 py-2.5 flex items-center justify-between text-xs"
                    >
                      <div className="flex items-center gap-2">
                        <span className="h-2.5 w-2.5 rounded-full bg-sky-500 animate-pulse" />
                        <span className="font-mono font-semibold text-slate-800">{w.address}</span>
                      </div>
                      <span className="font-mono text-[11px] text-slate-500">
                        id:{w.workerId.slice(0, 10)}
                      </span>
                    </div>
                  ))
                )}
              </div>
            </div>
          </div>
        </div>

        {/* Worker Load Balancing Bar Chart */}
        <div className="rounded-2xl border border-slate-200 bg-white p-5">
          <h3 className="text-sm font-bold text-slate-800 mb-3">
            Worker 节点任务分片负载均衡分布
          </h3>
          {data.workerDistribution.length === 0 ? (
            <div className="text-xs text-slate-400 py-8 text-center">暂无任务分片记录</div>
          ) : (
            <div className="space-y-3">
              {data.workerDistribution.map((w) => {
                const pct = Math.round((w.runCount / maxRuns) * 100);
                return (
                  <div key={w.workerId} className="space-y-1">
                    <div className="flex items-center justify-between text-xs">
                      <span className="font-mono text-slate-700 truncate max-w-[280px]">{w.workerId}</span>
                      <span className="font-mono font-semibold text-indigo-600">{w.runCount} runs</span>
                    </div>
                    <div className="h-2.5 rounded-full bg-slate-100 overflow-hidden">
                      <div
                        className="h-full rounded-full bg-gradient-to-r from-indigo-500 to-violet-500"
                        style={{ width: `${pct}%` }}
                      />
                    </div>
                  </div>
                );
              })}
            </div>
          )}

          {/* Disjob Scheduled Jobs Table */}
          <div className="mt-6 pt-4 border-t border-slate-100">
            <div className="text-xs font-semibold text-slate-600 mb-2">
              Disjob 核心调度作业（事件驱动触发 + 低频兜底）
            </div>
            <div className="space-y-2">
              {data.schedJobs.map((job) => {
                const stat = data.instanceStats.find((s) => s.jobId === job.jobId);
                return (
                  <div
                    key={job.jobId}
                    className="rounded-xl border border-slate-100 bg-slate-50 px-3 py-2 text-xs flex flex-wrap items-center justify-between gap-2"
                  >
                    <div>
                      <div className="font-mono font-semibold text-slate-800">{job.jobName}</div>
                      <div className="text-[11px] text-slate-500">
                        Group: {job.workerGroup} · 兜底周期: {job.triggerValue}s
                      </div>
                    </div>
                    <div className="text-right font-mono text-[11px]">
                      <div className="text-slate-700">总实例: {stat?.totalInstances ?? 0}</div>
                      <div className="text-indigo-600">事件驱动触发: {stat?.eventDrivenCount ?? 0}</div>
                    </div>
                  </div>
                );
              })}
            </div>
          </div>
        </div>
      </div>
    </div>
  );
}
