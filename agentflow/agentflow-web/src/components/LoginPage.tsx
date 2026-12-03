import { useState } from 'react';
import { Calendar, ShieldCheck, Cpu, GitBranch, Lock, ArrowRight } from 'lucide-react';
import { api, saveStoredSession } from '../api';
import type { AuthSession } from '../types';

interface Props {
  onLoginSuccess: (session: AuthSession) => void;
}

const DEMO_ACCOUNTS = [
  { username: 'alice', label: 'Alice · 实验室组长', role: 'ADMIN', desc: '可排期 + 批准代码合并主分支', color: 'bg-indigo-500' },
  { username: 'bob', label: 'Bob · 算法研发', role: 'MEMBER', desc: '可排期/打回，合并需组长审批', color: 'bg-emerald-500' },
  { username: 'carol', label: 'Carol · 后端工程', role: 'MEMBER', desc: '可排期/审查轨迹与 Diff', color: 'bg-amber-500' },
];

export function LoginPage({ onLoginSuccess }: Props) {
  const [username, setUsername] = useState('alice');
  const [password, setPassword] = useState('123456');
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState('');

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setError('');
    setLoading(true);
    try {
      const session = await api.login(username, password);
      saveStoredSession(session);
      onLoginSuccess(session);
    } catch (err) {
      setError(err instanceof Error ? err.message : '登录失败');
    } finally {
      setLoading(false);
    }
  };

  return (
    <div className="min-h-screen bg-gradient-to-br from-slate-50 via-indigo-50/40 to-slate-100 flex items-center justify-center p-6">
      <div className="max-w-5xl w-full grid grid-cols-1 lg:grid-cols-12 rounded-3xl overflow-hidden bg-white shadow-2xl shadow-indigo-950/10 border border-slate-200/80">
        {/* Left Brand Showcase */}
        <div className="lg:col-span-6 bg-gradient-to-br from-slate-900 via-indigo-950 to-slate-900 text-white p-10 flex flex-col justify-between">
          <div>
            <div className="flex items-center gap-3 mb-8">
              <div className="h-11 w-11 rounded-2xl bg-indigo-500 flex items-center justify-center shadow-lg shadow-indigo-500/30">
                <Calendar className="h-6 w-6 text-white" />
              </div>
              <div>
                <h1 className="text-xl font-bold tracking-tight">AgentFlow</h1>
                <p className="text-xs text-indigo-200/80">Team AI Scheduling & Distributed Execution</p>
              </div>
            </div>

            <h2 className="text-2xl font-bold leading-snug mb-3">
              像排课程表一样，<br />编排团队的 AI Agent 自动化集群
            </h2>
            <p className="text-sm text-slate-300 leading-relaxed mb-8">
              面向研发与实验室团队的通用 AI 协作排期平台：覆盖代码开发、技术文档/周报生成、实验分析与周期巡检；支持时间轴并发排期、DAG 依赖编排、隔离执行与 Diff 人工审批闭环。
            </p>

            <div className="space-y-4">
              <div className="flex items-start gap-3">
                <div className="h-8 w-8 rounded-lg bg-indigo-500/20 border border-indigo-400/30 flex items-center justify-center shrink-0 mt-0.5">
                  <Cpu className="h-4 w-4 text-indigo-300" />
                </div>
                <div>
                  <div className="text-sm font-semibold">Disjob 3.0 事件驱动分布式调度</div>
                  <div className="text-xs text-slate-400">异构分组 + JobSplitter 并行分片 + Fencing Token 防脑裂</div>
                </div>
              </div>
              <div className="flex items-start gap-3">
                <div className="h-8 w-8 rounded-lg bg-emerald-500/20 border border-emerald-400/30 flex items-center justify-center shrink-0 mt-0.5">
                  <GitBranch className="h-4 w-4 text-emerald-300" />
                </div>
                <div>
                  <div className="text-sm font-semibold">Git Worktree + 受限沙箱并发隔离</div>
                  <div className="text-xs text-slate-400">多 Agent 同仓库并发零冲突 + 流式 Turn 级预算/死循环熔断</div>
                </div>
              </div>
              <div className="flex items-start gap-3">
                <div className="h-8 w-8 rounded-lg bg-amber-500/20 border border-amber-400/30 flex items-center justify-center shrink-0 mt-0.5">
                  <ShieldCheck className="h-4 w-4 text-amber-300" />
                </div>
                <div>
                  <div className="text-sm font-semibold">JWT RBAC 权限与 HITL 审批门禁</div>
                  <div className="text-xs text-slate-400">Diff 在线审阅，组长批准后安全合并并自动解锁下游任务</div>
                </div>
              </div>
            </div>
          </div>

          <div className="mt-8 pt-6 border-t border-white/10 text-xs text-slate-400 flex items-center justify-between">
            <span>Spring Boot 3.5 · Disjob 3.0 · DeepSeek</span>
            <span className="font-mono text-indigo-300">v1.1 Enterprise</span>
          </div>
        </div>

        {/* Right Login Form */}
        <div className="lg:col-span-6 p-10 flex flex-col justify-center">
          <div className="mb-6">
            <div className="inline-flex items-center gap-1.5 text-xs font-medium text-indigo-600 bg-indigo-50 px-2.5 py-1 rounded-full mb-3">
              <Lock className="h-3.5 w-3.5" />
              <span>实验室成员 JWT 身份登录</span>
            </div>
            <h3 className="text-2xl font-bold text-slate-900">欢迎回来</h3>
            <p className="text-sm text-slate-500 mt-1">请选择或输入实验室账号进入共享排期日历</p>
          </div>

          <form onSubmit={handleSubmit} className="space-y-4">
            <div>
              <label className="block text-xs font-semibold text-slate-700 mb-1.5">用户名</label>
              <input
                required
                value={username}
                onChange={(e) => setUsername(e.target.value)}
                placeholder="输入用户名，如 alice"
                className="w-full rounded-xl border border-slate-300 bg-slate-50/70 px-3.5 py-2.5 text-sm text-slate-900 focus:border-indigo-500 focus:bg-white focus:outline-none focus:ring-2 focus:ring-indigo-500/20 transition"
              />
            </div>

            <div>
              <label className="block text-xs font-semibold text-slate-700 mb-1.5">密码</label>
              <input
                type="password"
                required
                value={password}
                onChange={(e) => setPassword(e.target.value)}
                placeholder="演示密码默认 123456"
                className="w-full rounded-xl border border-slate-300 bg-slate-50/70 px-3.5 py-2.5 text-sm text-slate-900 focus:border-indigo-500 focus:bg-white focus:outline-none focus:ring-2 focus:ring-indigo-500/20 transition"
              />
            </div>

            {error && (
              <div className="rounded-xl border border-rose-200 bg-rose-50 px-3.5 py-2.5 text-xs text-rose-700">
                {error}
              </div>
            )}

            <button
              type="submit"
              disabled={loading}
              className="w-full py-2.5 px-4 rounded-xl bg-indigo-600 hover:bg-indigo-700 text-white text-sm font-semibold flex items-center justify-center gap-2 shadow-lg shadow-indigo-600/25 transition disabled:opacity-50"
            >
              <span>{loading ? '正在验证身份...' : '登录进入排期看板'}</span>
              <ArrowRight className="h-4 w-4" />
            </button>
          </form>

          <div className="mt-7 pt-6 border-t border-slate-100">
            <div className="text-xs font-semibold text-slate-500 mb-2.5">快速填充演示账号（密码均为 123456）：</div>
            <div className="space-y-2">
              {DEMO_ACCOUNTS.map((acc) => (
                <button
                  key={acc.username}
                  type="button"
                  onClick={() => {
                    setUsername(acc.username);
                    setPassword('123456');
                  }}
                  className={`w-full text-left rounded-xl border px-3.5 py-2.5 transition flex items-center justify-between ${username === acc.username
                      ? 'border-indigo-400 bg-indigo-50/70'
                      : 'border-slate-200 hover:border-slate-300 bg-white'
                    }`}
                >
                  <div className="flex items-center gap-2.5">
                    <span className={`h-2.5 w-2.5 rounded-full ${acc.color}`} />
                    <div>
                      <div className="text-xs font-semibold text-slate-800">{acc.label}</div>
                      <div className="text-[11px] text-slate-500">{acc.desc}</div>
                    </div>
                  </div>
                  <span
                    className={`text-[10px] font-mono px-2 py-0.5 rounded-full font-semibold ${acc.role === 'ADMIN'
                        ? 'bg-indigo-100 text-indigo-700'
                        : 'bg-slate-100 text-slate-600'
                      }`}
                  >
                    {acc.role}
                  </span>
                </button>
              ))}
            </div>
          </div>
        </div>
      </div>
    </div>
  );
}
