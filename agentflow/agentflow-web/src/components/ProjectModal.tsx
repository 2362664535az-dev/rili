import { useState } from 'react';
import { X, FolderGit2 } from 'lucide-react';
import { api } from '../api';
import type { AfProject } from '../types';

interface Props {
  onClose: () => void;
  onCreated: (project: AfProject) => void;
}

export function ProjectModal({ onClose, onCreated }: Props) {
  const [name, setName] = useState('');
  const [repoPath, setRepoPath] = useState('D:/rilixiangmu01/demo-lab-repo');
  const [defaultBranch, setDefaultBranch] = useState('main');
  const [maxConcurrentRuns, setMaxConcurrentRuns] = useState(3);
  const [dailyTokenLimit, setDailyTokenLimit] = useState(2000000);
  const [description, setDescription] = useState('');
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setError('');
    setBusy(true);
    try {
      const created = await api.createProject({
        name,
        repoPath,
        defaultBranch,
        maxConcurrentRuns,
        dailyTokenLimit,
        description,
      });
      onCreated(created);
      onClose();
    } catch (err) {
      setError(err instanceof Error ? err.message : '创建项目失败');
    } finally {
      setBusy(false);
    }
  };

  return (
    <div className="fixed inset-0 z-50 bg-slate-900/50 backdrop-blur-xs flex items-center justify-center p-4">
      <div className="w-full max-w-lg rounded-2xl border border-slate-200 bg-white shadow-2xl overflow-hidden">
        <div className="px-6 py-4 border-b border-slate-100 flex items-center justify-between">
          <div className="flex items-center gap-2">
            <FolderGit2 className="h-5 w-5 text-indigo-600" />
            <h2 className="text-base font-bold text-slate-900">接入新的实验室 Git 项目</h2>
          </div>
          <button onClick={onClose} className="text-slate-400 hover:text-slate-600">
            <X className="h-5 w-5" />
          </button>
        </div>

        <form onSubmit={handleSubmit} className="p-6 space-y-4">
          <div>
            <label className="block text-xs font-semibold text-slate-700 mb-1">项目名称 *</label>
            <input
              required
              value={name}
              onChange={(e) => setName(e.target.value)}
              placeholder="例如：Lab-Vision-Experiments"
              className="w-full rounded-xl border border-slate-300 px-3 py-2 text-sm text-slate-900 focus:border-indigo-500 focus:outline-none"
            />
          </div>
          <div>
            <label className="block text-xs font-semibold text-slate-700 mb-1">本地 Git 仓库路径 *</label>
            <input
              required
              value={repoPath}
              onChange={(e) => setRepoPath(e.target.value)}
              className="w-full rounded-xl border border-slate-300 px-3 py-2 text-sm font-mono text-slate-900 focus:border-indigo-500 focus:outline-none"
            />
          </div>
          <div className="grid grid-cols-3 gap-3">
            <div>
              <label className="block text-xs font-semibold text-slate-700 mb-1">目标主分支</label>
              <input
                value={defaultBranch}
                onChange={(e) => setDefaultBranch(e.target.value)}
                className="w-full rounded-xl border border-slate-300 px-3 py-2 text-sm font-mono text-slate-900 focus:border-indigo-500 focus:outline-none"
              />
            </div>
            <div>
              <label className="block text-xs font-semibold text-slate-700 mb-1">最大并发 Agent</label>
              <input
                type="number"
                min={1}
                max={20}
                value={maxConcurrentRuns}
                onChange={(e) => setMaxConcurrentRuns(Number(e.target.value))}
                className="w-full rounded-xl border border-slate-300 px-3 py-2 text-sm text-slate-900 focus:border-indigo-500 focus:outline-none"
              />
            </div>
            <div>
              <label className="block text-xs font-semibold text-slate-700 mb-1">日 Token 上限</label>
              <input
                type="number"
                min={10000}
                step={100000}
                value={dailyTokenLimit}
                onChange={(e) => setDailyTokenLimit(Number(e.target.value))}
                className="w-full rounded-xl border border-slate-300 px-3 py-2 text-sm text-slate-900 focus:border-indigo-500 focus:outline-none"
              />
            </div>
          </div>
          <div>
            <label className="block text-xs font-semibold text-slate-700 mb-1">项目简介</label>
            <input
              value={description}
              onChange={(e) => setDescription(e.target.value)}
              placeholder="简述仓库用途..."
              className="w-full rounded-xl border border-slate-300 px-3 py-2 text-sm text-slate-900 focus:border-indigo-500 focus:outline-none"
            />
          </div>

          {error && (
            <div className="rounded-xl border border-rose-200 bg-rose-50 px-3 py-2 text-xs text-rose-700">
              {error}
            </div>
          )}

          <div className="flex justify-end gap-2 pt-2 border-t border-slate-100">
            <button type="button" onClick={onClose} className="px-4 py-2 rounded-xl text-xs text-slate-600 hover:bg-slate-100">
              取消
            </button>
            <button
              type="submit"
              disabled={busy}
              className="px-5 py-2 rounded-xl text-xs font-semibold bg-indigo-600 hover:bg-indigo-700 text-white"
            >
              {busy ? '创建中...' : '接入项目'}
            </button>
          </div>
        </form>
      </div>
    </div>
  );
}
