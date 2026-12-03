import { useState } from 'react';
import { X, Sparkles, GitFork, Repeat, Info } from 'lucide-react';
import type { AfScheduleTask } from '../types';
import { parseDependsOn } from '../types';

interface Props {
  existingTasks: AfScheduleTask[];
  editingTask: AfScheduleTask | null;
  defaultStartIso?: string;
  defaultEndIso?: string;
  onClose: () => void;
  onSubmit: (data: {
    title: string;
    prompt: string;
    scheduleType: string;
    cronExpr?: string;
    scheduledAt: string;
    endAt: string;
    dependsOnTaskIds: number[];
    maxBudgetTokens: number;
    version?: number;
  }) => Promise<void>;
}

const PROMPT_TEMPLATES = [
  {
    label: '💻 代码开发与单测',
    title: '实现指数移动平均 (EMA) 算法与单元测试',
    prompt:
      '在 src/metrics.py 中新增 exponential_moving_average(values, alpha) 函数（校验 alpha 在 (0, 1] 范围内），并在 tests/test_metrics.py 中补充完整单元测试，运行验证全部通过。',
  },
  {
    label: '📝 技术文档与设计整理',
    title: '梳理项目模块并生成架构与接口文档',
    prompt:
      '扫描当前仓库的目录结构与核心模块代码，在 docs/PROJECT_OVERVIEW.md 中生成结构清晰的中文设计文档、模块说明及快速上手示例，并同步更新 README.md 目录链接。',
  },
  {
    label: '📊 实验汇报与周期巡检',
    title: '每周自动运行评测脚本并汇总实验报告',
    prompt:
      '运行当前仓库全部测试与基准脚本，在 docs/WEEKLY_REPORT.md 生成本周实验结果、指标对比与待优化项清单，方便团队审批归档。',
  },
];

const CRON_PRESETS = [
  { label: '每天凌晨 02:00', expr: '0 0 2 * * *' },
  { label: '每周五 18:00', expr: '0 0 18 * * 5' },
  { label: '每小时整点', expr: '0 0 * * * *' },
];

function toInputLocal(dtStr?: string, offsetMin = 0): string {
  const d = dtStr ? new Date(dtStr) : new Date(Date.now() + offsetMin * 60000);
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}`;
}

export function TaskModal({
  existingTasks,
  editingTask,
  defaultStartIso,
  defaultEndIso,
  onClose,
  onSubmit,
}: Props) {
  const [title, setTitle] = useState(editingTask?.title ?? '');
  const [prompt, setPrompt] = useState(editingTask?.prompt ?? '');
  const [scheduleType, setScheduleType] = useState<string>(editingTask?.scheduleType ?? 'ONCE');
  const [cronExpr, setCronExpr] = useState<string>(editingTask?.cronExpr ?? '0 0 2 * * *');
  const [scheduledAt, setScheduledAt] = useState(
    toInputLocal(editingTask?.scheduledAt ?? defaultStartIso, 0),
  );
  const [endAt, setEndAt] = useState(toInputLocal(editingTask?.endAt ?? defaultEndIso, 60));
  const [dependsOn, setDependsOn] = useState<number[]>(
    editingTask ? parseDependsOn(editingTask.dependsOnJson) : [],
  );
  const [maxBudgetTokens, setMaxBudgetTokens] = useState(editingTask?.maxBudgetTokens ?? 200000);
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState('');

  const candidateDeps = existingTasks.filter((t) => t.id !== editingTask?.id);

  const toggleDep = (id: number) => {
    setDependsOn((prev) => (prev.includes(id) ? prev.filter((x) => x !== id) : [...prev, id]));
  };

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setError('');
    setSubmitting(true);
    try {
      await onSubmit({
        title,
        prompt,
        scheduleType,
        cronExpr: scheduleType === 'CRON' ? cronExpr : undefined,
        scheduledAt: scheduledAt.length === 16 ? `${scheduledAt}:00` : scheduledAt,
        endAt: endAt.length === 16 ? `${endAt}:00` : endAt,
        dependsOnTaskIds: dependsOn,
        maxBudgetTokens,
        version: editingTask?.version,
      });
      onClose();
    } catch (err) {
      setError(err instanceof Error ? err.message : '提交失败');
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <div className="fixed inset-0 z-50 bg-slate-900/50 backdrop-blur-xs flex items-center justify-center p-4">
      <div className="w-full max-w-2xl rounded-2xl border border-slate-200 bg-white shadow-2xl overflow-hidden">
        <div className="flex items-center justify-between border-b border-slate-100 px-6 py-4 bg-slate-50/70">
          <div>
            <h2 className="text-base font-bold text-slate-900">
              {editingTask ? `编辑排期任务 #${editingTask.id} (v${editingTask.version})` : '新建 AI 自动化排期任务'}
            </h2>
            <p className="text-xs text-slate-500 mt-0.5">
              支持代码开发、文档撰写、实验分析与周期巡检；到点且前置依赖审批合并后自动并发执行
            </p>
          </div>
          <button onClick={onClose} className="text-slate-400 hover:text-slate-600 p-1">
            <X className="h-5 w-5" />
          </button>
        </div>

        <form onSubmit={handleSubmit} className="p-6 space-y-4 max-h-[82vh] overflow-y-auto">
          {!editingTask && (
            <div>
              <div className="text-xs text-slate-500 mb-1.5 flex items-center gap-1.5">
                <Sparkles className="h-3.5 w-3.5 text-indigo-500" />
                <span>实验室常用任务模板：</span>
              </div>
              <div className="flex flex-wrap gap-2">
                {PROMPT_TEMPLATES.map((tpl) => (
                  <button
                    key={tpl.label}
                    type="button"
                    onClick={() => {
                      setTitle(tpl.title);
                      setPrompt(tpl.prompt);
                    }}
                    className="text-xs px-3 py-1.5 rounded-lg border border-indigo-200 bg-indigo-50 text-indigo-700 hover:bg-indigo-100 transition font-medium"
                  >
                    {tpl.label}
                  </button>
                ))}
              </div>
            </div>
          )}

          <div>
            <label className="block text-xs font-semibold text-slate-700 mb-1">任务标题 *</label>
            <input
              required
              value={title}
              onChange={(e) => setTitle(e.target.value)}
              placeholder="例如：实现 EMA 指数移动平均算法与单元测试"
              className="w-full rounded-xl border border-slate-300 bg-white px-3.5 py-2 text-sm text-slate-900 focus:border-indigo-500 focus:outline-none focus:ring-2 focus:ring-indigo-500/15"
            />
          </div>

          <div>
            <label className="block text-xs font-semibold text-slate-700 mb-1">
              交给 AI Agent 的任务说明（Prompt：代码 / 文档 / 实验 / 巡检皆可）*
            </label>
            <textarea
              required
              rows={3}
              value={prompt}
              onChange={(e) => setPrompt(e.target.value)}
              placeholder="明确目标产物（如修改的代码文件、生成的 Markdown/LaTeX 文档或实验报告）与校验标准..."
              className="w-full rounded-xl border border-slate-300 bg-white px-3.5 py-2 text-sm text-slate-900 focus:border-indigo-500 focus:outline-none focus:ring-2 focus:ring-indigo-500/15"
            />
          </div>

          {/* Schedule Mode: ONCE vs CRON */}
          <div className="rounded-xl border border-slate-200 bg-slate-50/70 p-3.5 space-y-3">
            <div className="flex items-center justify-between">
              <span className="text-xs font-semibold text-slate-700 flex items-center gap-1.5">
                <Repeat className="h-3.5 w-3.5 text-indigo-500" />
                排期触发模式
              </span>
              <div className="inline-flex rounded-lg border border-slate-200 bg-white p-0.5 text-xs">
                <button
                  type="button"
                  onClick={() => setScheduleType('ONCE')}
                  className={`px-3 py-1 rounded-md font-medium transition ${
                    scheduleType === 'ONCE' ? 'bg-indigo-600 text-white' : 'text-slate-600'
                  }`}
                >
                  单次排期
                </button>
                <button
                  type="button"
                  onClick={() => setScheduleType('CRON')}
                  className={`px-3 py-1 rounded-md font-medium transition ${
                    scheduleType === 'CRON' ? 'bg-indigo-600 text-white' : 'text-slate-600'
                  }`}
                >
                  周期定时 (CRON)
                </button>
              </div>
            </div>

            <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
              <div>
                <label className="block text-[11px] font-medium text-slate-600 mb-1">
                  {scheduleType === 'CRON' ? '首次触发时间 *' : '预约开始时间 *'}
                </label>
                <input
                  type="datetime-local"
                  required
                  value={scheduledAt}
                  onChange={(e) => setScheduledAt(e.target.value)}
                  className="w-full rounded-lg border border-slate-300 bg-white px-3 py-1.5 text-xs text-slate-900 focus:border-indigo-500 focus:outline-none"
                />
              </div>
              <div>
                <label className="block text-[11px] font-medium text-slate-600 mb-1">预计结束时间 *</label>
                <input
                  type="datetime-local"
                  required
                  value={endAt}
                  onChange={(e) => setEndAt(e.target.value)}
                  className="w-full rounded-lg border border-slate-300 bg-white px-3 py-1.5 text-xs text-slate-900 focus:border-indigo-500 focus:outline-none"
                />
              </div>
            </div>

            {scheduleType === 'CRON' && (
              <div className="space-y-1.5">
                <div className="flex items-center justify-between">
                  <label className="text-[11px] font-medium text-slate-600">
                    Spring 6 位 Cron 表达式（本轮审批合并后自动排至下一周期）：
                  </label>
                  <div className="flex gap-1.5">
                    {CRON_PRESETS.map((p) => (
                      <button
                        key={p.label}
                        type="button"
                        onClick={() => setCronExpr(p.expr)}
                        className="text-[10px] px-2 py-0.5 rounded bg-indigo-50 text-indigo-700 hover:bg-indigo-100"
                      >
                        {p.label}
                      </button>
                    ))}
                  </div>
                </div>
                <input
                  required
                  value={cronExpr}
                  onChange={(e) => setCronExpr(e.target.value)}
                  placeholder="0 0 2 * * *"
                  className="w-full rounded-lg border border-slate-300 bg-white px-3 py-1.5 text-xs font-mono text-slate-900 focus:border-indigo-500 focus:outline-none"
                />
              </div>
            )}
          </div>

          {/* Clear Explanation for Predecessor Dependencies */}
          <div className="rounded-xl border border-violet-200/80 bg-violet-50/40 p-3.5 space-y-2">
            <label className="block text-xs font-semibold text-violet-900 flex items-center gap-1.5">
              <GitFork className="h-3.5 w-3.5 text-violet-600" />
              <span>前置依赖任务（可选 · 自动进行 Kahn DAG 环检测）</span>
            </label>
            <p className="text-[11px] text-violet-700/90 flex items-start gap-1.5 leading-relaxed">
              <Info className="h-3.5 w-3.5 shrink-0 mt-0.5" />
              <span>
                <strong>什么是前置依赖？</strong> 比如任务 B 要用到任务 A 新写的算法函数，勾选任务 A 后，即使 B 到了预约时间，系统也会自动等待 A 跑完并经组长「批准合并到主分支」后，才自动拉取最新主分支启动 B。
              </span>
            </p>
            {candidateDeps.length === 0 ? (
              <p className="text-xs text-slate-500">当前项目暂无可选的前置任务（新建首个任务直接留空即可）</p>
            ) : (
              <div className="flex flex-wrap gap-2 pt-1">
                {candidateDeps.map((t) => {
                  const selected = dependsOn.includes(t.id);
                  return (
                    <button
                      key={t.id}
                      type="button"
                      onClick={() => toggleDep(t.id)}
                      className={`text-xs px-2.5 py-1 rounded-lg border transition ${
                        selected
                          ? 'border-violet-600 bg-violet-600 text-white font-medium'
                          : 'border-slate-200 bg-white text-slate-600 hover:border-violet-300'
                      }`}
                    >
                      #{t.id} {t.title}
                    </button>
                  );
                })}
              </div>
            )}
          </div>

          <div>
            <label className="block text-xs font-semibold text-slate-700 mb-1">
              单任务实时 Token 预算熔断上限（执行中每轮 Turn 实时校验，超限立即强杀止损）
            </label>
            <input
              type="number"
              min={1000}
              step={10000}
              value={maxBudgetTokens}
              onChange={(e) => setMaxBudgetTokens(Number(e.target.value))}
              className="w-52 rounded-xl border border-slate-300 bg-white px-3 py-2 text-sm text-slate-900 focus:border-indigo-500 focus:outline-none"
            />
          </div>

          {error && (
            <div className="rounded-xl border border-rose-200 bg-rose-50 px-3.5 py-2.5 text-xs text-rose-700">
              {error}
            </div>
          )}

          <div className="flex justify-end gap-2 pt-3 border-t border-slate-100">
            <button
              type="button"
              onClick={onClose}
              className="px-4 py-2 rounded-xl text-xs font-medium text-slate-600 hover:bg-slate-100"
            >
              取消
            </button>
            <button
              type="submit"
              disabled={submitting}
              className="px-5 py-2 rounded-xl text-xs font-semibold bg-indigo-600 hover:bg-indigo-700 text-white shadow-sm disabled:opacity-50"
            >
              {submitting ? '保存中...' : editingTask ? '保存修改（乐观锁校验）' : '加入课程表排期'}
            </button>
          </div>
        </form>
      </div>
    </div>
  );
}
