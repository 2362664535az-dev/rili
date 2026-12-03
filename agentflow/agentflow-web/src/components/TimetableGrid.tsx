import { useMemo, useState } from 'react';
import {
  ChevronLeft,
  ChevronRight,
  Clock,
  GitFork,
  Play,
  Repeat,
  Plus,
} from 'lucide-react';
import type { AfMember, AfScheduleTask, TaskStatus } from '../types';
import { parseDependsOn } from '../types';

interface Props {
  tasks: AfScheduleTask[];
  members: Map<number, AfMember>;
  onSelectTask: (task: AfScheduleTask) => void;
  onTriggerTask: (task: AfScheduleTask) => void;
  onCreateAtSlot: (startIso: string, endIso: string) => void;
}

const START_HOUR = 8;
const END_HOUR = 23;
const HOUR_HEIGHT = 64; // px per hour

const CARD_THEMES: Record<
  TaskStatus,
  { bg: string; border: string; accent: string; text: string; badge: string; label: string }
> = {
  SCHEDULED: {
    bg: 'bg-slate-50 hover:bg-slate-100/90',
    border: 'border-slate-200',
    accent: 'bg-slate-400',
    text: 'text-slate-800',
    badge: 'bg-slate-200/80 text-slate-700',
    label: '已排期',
  },
  PENDING_DEPS: {
    bg: 'bg-violet-50 hover:bg-violet-100/80',
    border: 'border-violet-200',
    accent: 'bg-violet-500',
    text: 'text-violet-950',
    badge: 'bg-violet-100 text-violet-700',
    label: '等前置',
  },
  QUEUED: {
    bg: 'bg-sky-50 hover:bg-sky-100/80',
    border: 'border-sky-200',
    accent: 'bg-sky-500',
    text: 'text-sky-950',
    badge: 'bg-sky-100 text-sky-700',
    label: '已入队',
  },
  RUNNING: {
    bg: 'bg-indigo-50 hover:bg-indigo-100/80',
    border: 'border-indigo-300',
    accent: 'bg-indigo-600',
    text: 'text-indigo-950',
    badge: 'bg-indigo-600 text-white',
    label: 'AI 开发中',
  },
  WAITING_APPROVAL: {
    bg: 'bg-amber-50 hover:bg-amber-100/90',
    border: 'border-amber-300',
    accent: 'bg-amber-500',
    text: 'text-amber-950',
    badge: 'bg-amber-500 text-white',
    label: '待审批',
  },
  SUCCEEDED: {
    bg: 'bg-emerald-50 hover:bg-emerald-100/80',
    border: 'border-emerald-200',
    accent: 'bg-emerald-500',
    text: 'text-emerald-950',
    badge: 'bg-emerald-100 text-emerald-700',
    label: '已合并',
  },
  FAILED: {
    bg: 'bg-rose-50 hover:bg-rose-100/80',
    border: 'border-rose-200',
    accent: 'bg-rose-500',
    text: 'text-rose-950',
    badge: 'bg-rose-100 text-rose-700',
    label: '失败/熔断',
  },
  CANCELLED: {
    bg: 'bg-slate-100/70 hover:bg-slate-100',
    border: 'border-slate-200',
    accent: 'bg-slate-400',
    text: 'text-slate-500',
    badge: 'bg-slate-200 text-slate-600',
    label: '已取消',
  },
};

function getMonday(base: Date): Date {
  const d = new Date(base);
  const day = d.getDay();
  const diff = day === 0 ? -6 : 1 - day;
  d.setDate(d.getDate() + diff);
  d.setHours(0, 0, 0, 0);
  return d;
}

function dateKey(d: Date): string {
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;
}

function formatHHMM(d: Date): string {
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${pad(d.getHours())}:${pad(d.getMinutes())}`;
}

interface PositionedTask {
  task: AfScheduleTask;
  top: number;
  height: number;
  lane: number;
  laneCount: number;
}

/**
 * Interval lane packing algorithm so overlapping concurrent AI tasks display side-by-side
 * cleanly like a modern timetable / Google Calendar.
 */
function layoutDayTasks(dayTasks: AfScheduleTask[]): PositionedTask[] {
  const sorted = [...dayTasks].sort(
    (a, b) => new Date(a.scheduledAt).getTime() - new Date(b.scheduledAt).getTime(),
  );
  const items = sorted.map((task) => {
    const s = new Date(task.scheduledAt);
    const e = new Date(task.endAt);
    const startMin = Math.max(START_HOUR * 60, s.getHours() * 60 + s.getMinutes());
    const rawEndMin = e.getHours() * 60 + e.getMinutes();
    const endMin = Math.min(END_HOUR * 60, Math.max(startMin + 45, rawEndMin));
    return {
      task,
      startMin,
      endMin,
      top: ((startMin - START_HOUR * 60) / 60) * HOUR_HEIGHT,
      height: Math.max(54, ((endMin - startMin) / 60) * HOUR_HEIGHT),
      lane: 0,
      laneCount: 1,
    };
  });

  // Assign lanes greedily within overlapping clusters
  const clusters: typeof items[] = [];
  for (const item of items) {
    const lastCluster = clusters[clusters.length - 1];
    if (lastCluster && lastCluster.some((x) => x.endMin > item.startMin)) {
      lastCluster.push(item);
    } else {
      clusters.push([item]);
    }
  }

  for (const cluster of clusters) {
    const laneEnds: number[] = [];
    for (const item of cluster) {
      let assigned = -1;
      for (let i = 0; i < laneEnds.length; i++) {
        if (laneEnds[i] <= item.startMin) {
          assigned = i;
          laneEnds[i] = item.endMin;
          break;
        }
      }
      if (assigned === -1) {
        assigned = laneEnds.length;
        laneEnds.push(item.endMin);
      }
      item.lane = assigned;
    }
    const totalLanes = Math.max(1, laneEnds.length);
    for (const item of cluster) {
      item.laneCount = totalLanes;
    }
  }

  return items;
}

export function TimetableGrid({ tasks, members, onSelectTask, onTriggerTask, onCreateAtSlot }: Props) {
  const [weekOffset, setWeekOffset] = useState(0);

  const weekDays = useMemo(() => {
    const today = new Date();
    const todayStr = dateKey(today);
    const monday = getMonday(today);
    monday.setDate(monday.getDate() + weekOffset * 7);
    const labels = ['周一', '周二', '周三', '周四', '周五', '周六', '周日'];
    return labels.map((weekLabel, idx) => {
      const d = new Date(monday);
      d.setDate(monday.getDate() + idx);
      return {
        date: d,
        key: dateKey(d),
        weekLabel,
        dayNum: d.getDate(),
        monthNum: d.getMonth() + 1,
        isToday: dateKey(d) === todayStr,
      };
    });
  }, [weekOffset]);

  const hours = useMemo(
    () => Array.from({ length: END_HOUR - START_HOUR }, (_, i) => START_HOUR + i),
    [],
  );

  const now = new Date();
  const nowMinutes = now.getHours() * 60 + now.getMinutes();
  const showNowLine = nowMinutes >= START_HOUR * 60 && nowMinutes <= END_HOUR * 60;
  const nowTop = ((nowMinutes - START_HOUR * 60) / 60) * HOUR_HEIGHT;

  const handleEmptySlotClick = (day: Date, hour: number) => {
    const pad = (n: number) => String(n).padStart(2, '0');
    const prefix = `${day.getFullYear()}-${pad(day.getMonth() + 1)}-${pad(day.getDate())}`;
    const startIso = `${prefix}T${pad(hour)}:00:00`;
    const endHour = Math.min(23, hour + 1);
    const endIso = `${prefix}T${pad(endHour)}:00:00`;
    onCreateAtSlot(startIso, endIso);
  };

  return (
    <div className="rounded-2xl border border-slate-200 bg-white shadow-sm overflow-hidden flex flex-col">
      {/* Timetable Top Navigation Bar */}
      <div className="px-5 py-3.5 border-b border-slate-200 bg-slate-50/70 flex flex-wrap items-center justify-between gap-3">
        <div className="flex items-center gap-3">
          <div className="inline-flex items-center rounded-xl border border-slate-200 bg-white p-0.5 shadow-xs">
            <button
              onClick={() => setWeekOffset((w) => w - 1)}
              className="p-1.5 rounded-lg text-slate-600 hover:bg-slate-100"
              title="上一周"
            >
              <ChevronLeft className="h-4 w-4" />
            </button>
            <button
              onClick={() => setWeekOffset(0)}
              className="px-3 py-1 text-xs font-semibold text-slate-700 hover:bg-slate-100 rounded-lg"
            >
              本周
            </button>
            <button
              onClick={() => setWeekOffset((w) => w + 1)}
              className="p-1.5 rounded-lg text-slate-600 hover:bg-slate-100"
              title="下一周"
            >
              <ChevronRight className="h-4 w-4" />
            </button>
          </div>
          <div className="text-sm font-bold text-slate-800">
            {weekDays[0].monthNum}月{weekDays[0].dayNum}日 — {weekDays[6].monthNum}月{weekDays[6].dayNum}日
          </div>
          <span className="hidden sm:inline text-xs text-slate-400">
            点击任意空白课格即可快速排期 · 同时间段并发任务自动并排展示
          </span>
        </div>

        <div className="flex flex-wrap items-center gap-3 text-[11px] text-slate-600">
          <span className="flex items-center gap-1"><span className="h-2.5 w-2.5 rounded-sm bg-indigo-500" />AI 开发中</span>
          <span className="flex items-center gap-1"><span className="h-2.5 w-2.5 rounded-sm bg-amber-500" />待代码审批</span>
          <span className="flex items-center gap-1"><span className="h-2.5 w-2.5 rounded-sm bg-violet-500" />等前置合并</span>
          <span className="flex items-center gap-1"><span className="h-2.5 w-2.5 rounded-sm bg-emerald-500" />已合并</span>
        </div>
      </div>

      {/* Week Header Row (Monday - Sunday) */}
      <div className="grid grid-cols-[64px_repeat(7,minmax(130px,1fr))] border-b border-slate-200 bg-white overflow-x-auto">
        <div className="py-3 text-center text-[11px] font-medium text-slate-400 border-r border-slate-100">
          时段
        </div>
        {weekDays.map((day) => {
          const count = tasks.filter((t) => dateKey(new Date(t.scheduledAt)) === day.key).length;
          return (
            <div
              key={day.key}
              className={`py-2.5 px-2 text-center border-r border-slate-100 last:border-r-0 ${
                day.isToday ? 'bg-indigo-50/60' : ''
              }`}
            >
              <div className="text-[11px] font-medium text-slate-500">{day.weekLabel}</div>
              <div className="mt-0.5 flex items-center justify-center gap-1.5">
                <span
                  className={`inline-flex h-7 w-7 items-center justify-center rounded-full text-sm font-bold ${
                    day.isToday ? 'bg-indigo-600 text-white shadow-sm' : 'text-slate-800'
                  }`}
                >
                  {day.dayNum}
                </span>
                {count > 0 && (
                  <span className="text-[10px] font-mono px-1.5 py-0.5 rounded-full bg-slate-100 text-slate-600">
                    {count}
                  </span>
                )}
              </div>
            </div>
          );
        })}
      </div>

      {/* Scrollable Course-Timetable Grid */}
      <div className="overflow-auto max-h-[620px]">
        <div
          className="grid grid-cols-[64px_repeat(7,minmax(130px,1fr))] relative"
          style={{ height: `${hours.length * HOUR_HEIGHT}px` }}
        >
          {/* Left Hour Axis */}
          <div className="border-r border-slate-200 bg-slate-50/50 relative">
            {hours.map((h) => (
              <div
                key={h}
                style={{ height: `${HOUR_HEIGHT}px` }}
                className="border-b border-slate-100 px-2 pt-1 text-right text-[11px] font-mono text-slate-400"
              >
                {String(h).padStart(2, '0')}:00
              </div>
            ))}
          </div>

          {/* 7 Day Columns */}
          {weekDays.map((day) => {
            const dayTasks = tasks.filter((t) => dateKey(new Date(t.scheduledAt)) === day.key);
            const positioned = layoutDayTasks(dayTasks);

            return (
              <div
                key={day.key}
                className={`relative border-r border-slate-100 last:border-r-0 ${
                  day.isToday ? 'bg-indigo-50/20' : 'bg-white'
                }`}
              >
                {/* Clickable Hourly Background Cells */}
                {hours.map((h) => (
                  <div
                    key={h}
                    onClick={() => handleEmptySlotClick(day.date, h)}
                    style={{ height: `${HOUR_HEIGHT}px` }}
                    className="border-b border-slate-100 hover:bg-indigo-50/40 cursor-pointer group relative transition-colors"
                  >
                    <span className="hidden group-hover:flex items-center justify-center absolute inset-0 text-[10px] text-indigo-400 font-medium gap-0.5 pointer-events-none">
                      <Plus className="h-3 w-3" />
                      {String(h).padStart(2, '0')}:00 排期
                    </span>
                  </div>
                ))}

                {/* Current Time Indicator */}
                {day.isToday && showNowLine && (
                  <div
                    style={{ top: `${nowTop}px` }}
                    className="absolute left-0 right-0 z-20 pointer-events-none flex items-center"
                  >
                    <span className="h-2.5 w-2.5 rounded-full bg-rose-500 -ml-1.5 shadow" />
                    <div className="h-[2px] flex-1 bg-rose-500/80" />
                  </div>
                )}

                {/* Positioned Task Blocks (Course Cards) */}
                {positioned.map(({ task, top, height, lane, laneCount }) => {
                  const theme = CARD_THEMES[task.status] ?? CARD_THEMES.SCHEDULED;
                  const deps = parseDependsOn(task.dependsOnJson);
                  const creator = members.get(task.creatorId);
                  const widthPct = 100 / laneCount;
                  const leftPct = lane * widthPct;

                  return (
                    <div
                      key={task.id}
                      onClick={(e) => {
                        e.stopPropagation();
                        onSelectTask(task);
                      }}
                      style={{
                        top: `${top + 2}px`,
                        height: `${height - 4}px`,
                        left: `calc(${leftPct}% + 3px)`,
                        width: `calc(${widthPct}% - 6px)`,
                      }}
                      className={`absolute z-10 rounded-xl border ${theme.border} ${theme.bg} shadow-xs hover:shadow-md cursor-pointer overflow-hidden flex transition-all`}
                    >
                      <div className={`w-1.5 shrink-0 ${theme.accent}`} />
                      <div className="flex-1 p-1.5 min-w-0 flex flex-col justify-between">
                        <div>
                          <div className="flex items-center justify-between gap-1">
                            <span
                              className={`text-[10px] px-1.5 py-0.5 rounded-md font-semibold truncate ${theme.badge} ${
                                task.status === 'RUNNING' ? 'animate-pulse' : ''
                              }`}
                            >
                              {theme.label}
                            </span>
                            {task.scheduleType === 'CRON' && (
                              <span title={`周期定时: ${task.cronExpr}`} className="text-indigo-500">
                                <Repeat className="h-3 w-3" />
                              </span>
                            )}
                          </div>
                          <div className={`text-[11px] font-bold leading-tight mt-1 line-clamp-2 ${theme.text}`}>
                            #{task.id} {task.title}
                          </div>
                        </div>

                        <div className="flex items-center justify-between gap-1 mt-1">
                          <span className="text-[10px] font-mono text-slate-500 flex items-center gap-0.5 truncate">
                            <Clock className="h-2.5 w-2.5 shrink-0" />
                            {formatHHMM(new Date(task.scheduledAt))}
                          </span>

                          <div className="flex items-center gap-1 shrink-0">
                            {deps.length > 0 && (
                              <span
                                title={`前置依赖任务: ${deps.map((d) => '#' + d).join(', ')}`}
                                className="text-[9px] font-mono px-1 rounded bg-violet-100 text-violet-700 flex items-center gap-0.5"
                              >
                                <GitFork className="h-2.5 w-2.5" />
                                #{deps[0]}
                              </span>
                            )}
                            {creator && (
                              <span
                                title={creator.displayName}
                                className="h-3.5 w-3.5 rounded-full text-[9px] text-white font-bold flex items-center justify-center"
                                style={{ backgroundColor: creator.avatarColor }}
                              >
                                {creator.username[0].toUpperCase()}
                              </span>
                            )}
                            {['SCHEDULED', 'PENDING_DEPS', 'FAILED', 'CANCELLED'].includes(task.status) && (
                              <button
                                onClick={(e) => {
                                  e.stopPropagation();
                                  onTriggerTask(task);
                                }}
                                title="立即触发执行"
                                className="p-0.5 rounded bg-indigo-600 text-white hover:bg-indigo-700"
                              >
                                <Play className="h-2.5 w-2.5" />
                              </button>
                            )}
                          </div>
                        </div>
                      </div>
                    </div>
                  );
                })}
              </div>
            );
          })}
        </div>
      </div>
    </div>
  );
}
