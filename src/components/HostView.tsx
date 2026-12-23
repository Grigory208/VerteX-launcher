import { useState, useEffect, useCallback, useRef } from 'react';
import {
  Server, Loader2, Play, Square, Terminal, FolderOpen, Trash2, Download,
  CheckCircle2, XCircle, RefreshCw, Cpu,
} from 'lucide-react';

// ═══════════════════ СВОЙ СЕРВЕР — ЛОКАЛЬНЫЙ ХОСТИНГ (фаза 19b) ═══════════════════
// Выбрал ядро → выбрал версию из доступных → лаунчер сам качает jar,
// принимает eula, пишет server.properties и start.bat → запуск с консолью.

const CORES = [
  { id: 'paper', label: 'Paper', hint: 'Быстрое и стабильное. Самый популярный выбор для выживания и мини-игр.' },
  { id: 'purpur', label: 'Purpur', hint: 'Форк Paper с сотнями настроек геймплея.' },
  { id: 'vanilla', label: 'Vanilla', hint: 'Официальный сервер Mojang, без плагинов.' },
  { id: 'fabric', label: 'Fabric', hint: 'Сервер с поддержкой модов Fabric.' },
];

const RAM_OPTIONS = [1024, 2048, 4096, 8192];

interface LocalServerMeta {
  id: string; name: string; core: string; coreLabel?: string;
  gameVersion: string; build?: string; ramMb: number; running?: boolean;
}

export function HostView() {
  const [core, setCore] = useState('paper');
  const [versions, setVersions] = useState<string[]>([]);
  const [versionsLoading, setVersionsLoading] = useState(false);
  const [versionsError, setVersionsError] = useState('');
  const [gameVersion, setGameVersion] = useState('');
  const [serverName, setServerName] = useState('');
  const [ram, setRam] = useState(2048);
  const [creating, setCreating] = useState(false);
  const [createResult, setCreateResult] = useState<{ ok: boolean; text: string } | null>(null);
  const [servers, setServers] = useState<LocalServerMeta[]>([]);
  const [busy, setBusy] = useState<Record<string, string>>({});
  const [openConsole, setOpenConsole] = useState<string | null>(null);
  const [logs, setLogs] = useState<Record<string, string[]>>({});
  const [commands, setCommands] = useState<Record<string, string>>({});
  const logBoxRef = useRef<HTMLDivElement>(null);

  const readSettings = () => {
    try {
      const raw = localStorage.getItem('vertex-launcher-settings');
      return raw ? JSON.parse(raw) : { gamePath: '', javaFlavor: 'graalvm', javaPath: '' };
    } catch { return { gamePath: '', javaFlavor: 'graalvm', javaPath: '' }; }
  };

  const refreshList = useCallback(async () => {
    try {
      const api = (window as any).electronAPI;
      const settings = readSettings();
      const r = await api?.localServerList?.({ gamePath: settings.gamePath || '' });
      setServers(r?.servers || []);
    } catch { /* */ }
  }, []);

  useEffect(() => { refreshList(); }, [refreshList]);

  // Логи серверов из main-процесса
  useEffect(() => {
    const api = (window as any).electronAPI;
    const offLog = api?.onLocalServerLog?.(({ id, line }: { id: string; line: string }) => {
      setLogs((l) => {
        const arr = [...(l[id] || []), line];
        return { ...l, [id]: arr.slice(-500) };
      });
    });
    const offStatus = api?.onLocalServerStatus?.(() => {
      refreshList();
    });
    return () => { offLog?.(); offStatus?.(); };
  }, [refreshList]);

  // Автоскролл консоли
  useEffect(() => {
    if (openConsole && logBoxRef.current) logBoxRef.current.scrollTop = logBoxRef.current.scrollHeight;
  }, [logs, openConsole]);

  const loadVersions = useCallback(async (c: string) => {
    setVersionsLoading(true);
    setVersionsError('');
    setVersions([]);
    setGameVersion('');
    try {
      const api = (window as any).electronAPI;
      const r = await api?.serverCoreVersions?.({ core: c });
      setVersions(r?.versions || []);
      if (r && !r.success) setVersionsError(r.error || 'ошибка загрузки версий');
      if (r?.versions?.length) setGameVersion(r.versions[0]);
    } catch (e: any) {
      setVersionsError(e?.message || String(e));
    }
    setVersionsLoading(false);
  }, []);

  useEffect(() => { loadVersions(core); }, [core, loadVersions]);

  const doCreate = async () => {
    setCreating(true);
    setCreateResult(null);
    try {
      const api = (window as any).electronAPI;
      const settings = readSettings();
      const name = serverName.trim() || `${CORES.find((c) => c.id === core)?.label || core} ${gameVersion}`;
      const r = await api?.localServerCreate?.({
        name, core, gameVersion, ramMb: ram,
        gamePath: settings.gamePath || '', javaFlavor: settings.javaFlavor || 'graalvm', javaPath: settings.javaPath || '',
      });
      if (r?.success) {
        setCreateResult({ ok: true, text: `Сервер «${name}» готов: jar скачан, eula принята, start.bat создан. Жмите «Запуск».` });
        setServerName('');
        await refreshList();
      } else {
        setCreateResult({ ok: false, text: r?.error || 'не удалось создать сервер' });
      }
    } catch (e: any) {
      setCreateResult({ ok: false, text: e?.message || String(e) });
    }
    setCreating(false);
  };

  const setBusyFlag = (id: string, flag?: string) => setBusy((b) => ({ ...b, [id]: flag || '' }));

  const doStart = async (id: string) => {
    setBusyFlag(id, 'start');
    try {
      const api = (window as any).electronAPI;
      const settings = readSettings();
      const r = await api?.localServerStart?.({ id, gamePath: settings.gamePath || '', javaFlavor: settings.javaFlavor || 'graalvm', javaPath: settings.javaPath || '' });
      if (!r?.success) alert(r?.error || 'не удалось запустить');
    } catch (e: any) { alert(e?.message || String(e)); }
    setBusyFlag(id);
    refreshList();
  };

  const doStop = async (id: string) => {
    setBusyFlag(id, 'stop');
    try {
      const api = (window as any).electronAPI;
      await api?.localServerStop?.({ id });
    } catch (e: any) { alert(e?.message || String(e)); }
    setBusyFlag(id);
    setTimeout(refreshList, 1500);
  };

  const doCommand = async (id: string) => {
    const cmd = (commands[id] || '').trim();
    if (!cmd) return;
    try {
      const api = (window as any).electronAPI;
      await api?.localServerCommand?.({ id, command: cmd });
      setCommands((c) => ({ ...c, [id]: '' }));
    } catch { /* */ }
  };

  const doDelete = async (s: LocalServerMeta) => {
    if (!confirm(`Удалить сервер «${s.name}» со всеми файлами (мир, конфиги)?`)) return;
    try {
      const api = (window as any).electronAPI;
      const settings = readSettings();
      const r = await api?.localServerDelete?.({ id: s.id, gamePath: settings.gamePath || '' });
      if (r && !r.success) alert(r.error);
      await refreshList();
    } catch { /* */ }
  };

  const doOpenFolder = async (id: string) => {
    try {
      const api = (window as any).electronAPI;
      const settings = readSettings();
      await api?.localServerOpenFolder?.({ id, gamePath: settings.gamePath || '' });
    } catch { /* */ }
  };

  const activeCore = CORES.find((c) => c.id === core)!;

  return (
    <div className="h-full overflow-y-auto p-6 md:p-10">
      <div className="max-w-4xl mx-auto space-y-6">
        <header className="flex items-start gap-4">
          <div className="w-12 h-12 rounded-xl bg-launcher-primary/15 border border-launcher-primary/30 flex items-center justify-center shrink-0">
            <Server className="w-6 h-6 text-launcher-primary" />
          </div>
          <div>
            <h1 className="text-2xl font-bold font-display">Свой сервер</h1>
            <p className="text-launcher-muted text-sm mt-1">
              Лаунчер сам скачает ядро сервера, примет eula и создаст start.bat — вам останется нажать «Запуск».
              Друзья смогут подключиться по вашему IP (для интернета откройте порт 25565).
            </p>
          </div>
        </header>

        {/* Создание */}
        <section className="bg-launcher-surface border border-launcher-border rounded-xl p-5 space-y-4">
          <h2 className="text-sm font-semibold flex items-center gap-2"><Download className="w-4 h-4 text-launcher-primary" /> Создать сервер</h2>

          <div className="grid grid-cols-2 md:grid-cols-4 gap-2">
            {CORES.map((c) => (
              <button
                key={c.id}
                onClick={() => setCore(c.id)}
                className={`px-3 py-2.5 rounded-lg border text-sm font-medium transition ${
                  core === c.id
                    ? 'border-launcher-primary bg-launcher-primary/15 text-launcher-primary'
                    : 'border-launcher-border text-launcher-muted hover:border-launcher-primary/40'
                }`}
              >
                {c.label}
              </button>
            ))}
          </div>
          <p className="text-xs text-launcher-muted">{activeCore.hint}</p>

          <div className="flex flex-wrap items-end gap-4">
            <div className="min-w-[180px]">
              <label className="block text-xs text-launcher-muted mb-1.5">Версия Minecraft</label>
              <select
                value={gameVersion}
                onChange={(e) => setGameVersion(e.target.value)}
                disabled={versionsLoading || !versions.length}
                className="bg-launcher-elevated border border-launcher-border rounded-lg px-3 py-2 text-sm w-full"
              >
                {versionsLoading && <option>загрузка…</option>}
                {!versionsLoading && !versions.length && <option value="">нет версий</option>}
                {versions.map((v) => <option key={v} value={v}>{v}</option>)}
              </select>
            </div>
            <div className="flex-1 min-w-[180px]">
              <label className="block text-xs text-launcher-muted mb-1.5">Название (необязательно)</label>
              <input
                value={serverName} onChange={(e) => setServerName(e.target.value)}
                placeholder={`Мой ${activeCore.label} сервер`}
                className="bg-launcher-elevated border border-launcher-border rounded-lg px-3 py-2 text-sm w-full"
              />
            </div>
            <div>
              <label className="block text-xs text-launcher-muted mb-1.5 flex items-center gap-1"><Cpu className="w-3 h-3" /> RAM</label>
              <select value={ram} onChange={(e) => setRam(Number(e.target.value))} className="bg-launcher-elevated border border-launcher-border rounded-lg px-3 py-2 text-sm">
                {RAM_OPTIONS.map((r) => <option key={r} value={r}>{r >= 1024 ? `${r / 1024} ГБ` : `${r} МБ`}</option>)}
              </select>
            </div>
            <button
              onClick={doCreate}
              disabled={creating || !gameVersion}
              className="flex items-center gap-2 px-5 py-2.5 rounded-lg bg-launcher-primary text-launcher-bg font-semibold text-sm hover:brightness-110 disabled:opacity-50"
            >
              {creating ? <><Loader2 className="w-4 h-4 animate-spin" /> Скачиваю jar…</> : <><Download className="w-4 h-4" /> Создать</>}
            </button>
          </div>

          {versionsError && <p className="text-xs text-launcher-danger flex items-center gap-1.5"><XCircle className="w-3.5 h-3.5" /> {versionsError}</p>}
          {createResult && (
            <p className={`text-xs flex items-center gap-1.5 ${createResult.ok ? 'text-green-400' : 'text-launcher-danger'}`}>
              {createResult.ok ? <CheckCircle2 className="w-3.5 h-3.5" /> : <XCircle className="w-3.5 h-3.5" />} {createResult.text}
            </p>
          )}
          <p className="text-[11px] text-launcher-muted">
            Что лаунчер делает сам: скачивает jar ядра → создаёт eula.txt (принимаем за вас) → server.properties (онлайн-режим выключен — заходить можно с этого лаунчера) → start.bat с выбранной RAM и нужной Java.
          </p>
        </section>

        {/* Список серверов */}
        <section className="space-y-3">
          <div className="flex items-center justify-between">
            <h2 className="text-sm font-semibold">Мои серверы ({servers.length})</h2>
            <button onClick={refreshList} className="flex items-center gap-1.5 text-xs text-launcher-muted hover:text-launcher-text">
              <RefreshCw className="w-3.5 h-3.5" /> Обновить
            </button>
          </div>

          {servers.length === 0 && (
            <div className="bg-launcher-surface border border-launcher-border rounded-xl p-8 text-center text-sm text-launcher-muted">
              Пока ни одного сервера. Создайте первый выше — займёт пару минут.
            </div>
          )}

          {servers.map((s) => (
            <div key={s.id} className="bg-launcher-surface border border-launcher-border rounded-xl p-4">
              <div className="flex flex-wrap items-center gap-3">
                <div className="flex-1 min-w-[180px]">
                  <div className="flex items-center gap-2">
                    <span className={`w-2.5 h-2.5 rounded-full ${s.running ? 'bg-green-400 animate-pulse' : 'bg-launcher-muted/40'}`} />
                    <p className="text-sm font-medium">{s.name}</p>
                  </div>
                  <p className="text-xs text-launcher-muted mt-0.5">
                    {s.coreLabel || s.core} · {s.gameVersion} · сборка {s.build || '—'} · {(s.ramMb / 1024).toFixed(0)} ГБ RAM
                  </p>
                </div>
                {s.running ? (
                  <button onClick={() => doStop(s.id)} disabled={busy[s.id] === 'stop'} className="flex items-center gap-1.5 px-3 py-1.5 rounded-lg border border-launcher-danger/40 text-launcher-danger text-xs hover:bg-launcher-danger/10 disabled:opacity-50">
                    {busy[s.id] === 'stop' ? <Loader2 className="w-3.5 h-3.5 animate-spin" /> : <Square className="w-3.5 h-3.5" />} Остановить
                  </button>
                ) : (
                  <button onClick={() => doStart(s.id)} disabled={!!busy[s.id]} className="flex items-center gap-1.5 px-3 py-1.5 rounded-lg bg-launcher-primary text-launcher-bg text-xs font-semibold hover:brightness-110 disabled:opacity-50">
                    {busy[s.id] === 'start' ? <Loader2 className="w-3.5 h-3.5 animate-spin" /> : <Play className="w-3.5 h-3.5" />} Запуск
                  </button>
                )}
                <button onClick={() => setOpenConsole(openConsole === s.id ? null : s.id)} className="flex items-center gap-1.5 px-3 py-1.5 rounded-lg border border-launcher-border text-xs hover:border-launcher-primary/50">
                  <Terminal className="w-3.5 h-3.5" /> Консоль
                </button>
                <button onClick={() => doOpenFolder(s.id)} className="p-2 rounded-lg border border-launcher-border hover:border-launcher-primary/50" title="Открыть папку сервера">
                  <FolderOpen className="w-4 h-4 text-launcher-muted" />
                </button>
                <button onClick={() => doDelete(s)} disabled={s.running} className="p-2 rounded-lg border border-launcher-border hover:border-launcher-danger/50 disabled:opacity-40" title="Удалить сервер">
                  <Trash2 className="w-4 h-4 text-launcher-muted" />
                </button>
              </div>

              {openConsole === s.id && (
                <div className="mt-3">
                  <div ref={logBoxRef} className="bg-black/70 border border-launcher-border rounded-lg p-3 h-56 overflow-y-auto font-mono text-[11px] leading-relaxed text-green-300/90">
                    {(logs[s.id] || []).length === 0
                      ? <span className="text-launcher-muted">— лог пуст. Запустите сервер — здесь появится консоль. —</span>
                      : (logs[s.id] || []).map((l, i) => <div key={i} className="whitespace-pre-wrap break-all">{l}</div>)}
                  </div>
                  <div className="flex gap-2 mt-2">
                    <input
                      value={commands[s.id] || ''}
                      onChange={(e) => setCommands((c) => ({ ...c, [s.id]: e.target.value }))}
                      onKeyDown={(e) => { if (e.key === 'Enter') doCommand(s.id); }}
                      placeholder="Команда серверу: say Привет, op Ник, whitelist add …"
                      className="flex-1 bg-launcher-elevated border border-launcher-border rounded-lg px-3 py-2 text-sm font-mono"
                    />
                    <button onClick={() => doCommand(s.id)} className="px-4 py-2 rounded-lg bg-launcher-elevated border border-launcher-border text-sm hover:border-launcher-primary/50">
                      Отправить
                    </button>
                  </div>
                </div>
              )}
            </div>
          ))}
        </section>
      </div>
    </div>
  );
}
