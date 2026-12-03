import { FileCode2 } from 'lucide-react';
import type { DiffFileStat } from '../types';

interface Props {
  diffContent: string;
  files: DiffFileStat[];
  totalAdditions: number;
  totalDeletions: number;
}

export function DiffViewer({ diffContent, files, totalAdditions, totalDeletions }: Props) {
  const lines = diffContent ? diffContent.split('\n') : [];

  return (
    <div className="space-y-3">
      <div className="flex flex-wrap items-center justify-between gap-2 rounded-xl border border-slate-200 bg-slate-50 px-3.5 py-2.5 text-xs">
        <div className="flex items-center gap-2 text-slate-700 font-medium">
          <FileCode2 className="h-4 w-4 text-indigo-600" />
          <span>变更文件：{files.length} 个</span>
        </div>
        <div className="flex items-center gap-3 font-mono font-semibold">
          <span className="text-emerald-600">+{totalAdditions}</span>
          <span className="text-rose-600">-{totalDeletions}</span>
        </div>
      </div>

      {files.length > 0 && (
        <div className="grid grid-cols-1 gap-1.5">
          {files.map((f) => (
            <div
              key={f.path}
              className="flex items-center justify-between rounded-lg border border-slate-200 bg-white px-3 py-1.5 text-xs font-mono"
            >
              <span className="text-slate-700 truncate">{f.path}</span>
              <span className="shrink-0 ml-2 font-semibold">
                <span className="text-emerald-600 mr-2">+{f.additions}</span>
                <span className="text-rose-600">-{f.deletions}</span>
              </span>
            </div>
          ))}
        </div>
      )}

      <div className="rounded-xl border border-slate-800 bg-slate-950 overflow-hidden shadow-inner">
        <div className="border-b border-slate-800 bg-slate-900 px-3.5 py-2 text-xs text-slate-400 font-mono">
          Unified Git Diff
        </div>
        {lines.length === 0 ? (
          <div className="p-6 text-center text-xs text-slate-500">当前分支暂无代码变更 Diff</div>
        ) : (
          <pre className="p-3 text-xs font-mono overflow-x-auto max-h-[380px] overflow-y-auto leading-5">
            {lines.map((line, idx) => {
              let cls = 'text-slate-300';
              if (line.startsWith('+++') || line.startsWith('---') || line.startsWith('diff --git')) {
                cls = 'text-slate-400 font-semibold';
              } else if (line.startsWith('@@')) {
                cls = 'text-sky-400 bg-sky-500/10';
              } else if (line.startsWith('+')) {
                cls = 'text-emerald-300 bg-emerald-500/10';
              } else if (line.startsWith('-')) {
                cls = 'text-rose-300 bg-rose-500/10';
              }
              return (
                <div key={idx} className={`px-2 ${cls}`}>
                  {line || ' '}
                </div>
              );
            })}
          </pre>
        )}
      </div>
    </div>
  );
}
