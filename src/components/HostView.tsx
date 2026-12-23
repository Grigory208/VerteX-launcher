import { useState, useEffect, useCallback, useRef } from 'react';
import {
  Server, Loader2, Play, Square, Terminal, FolderOpen, Trash2, Download,
  CheckCircle2, XCircle, RefreshCw, Cpu, Sparkles, Bot, Puzzle, Blocks, Globe,
} from 'lucide-react';

// ═══════════════════════ СВОЙ СЕРВЕР — ЛОКАЛЬНЫЙ ХОСТИНГ (фаза 19b/19c) ═══════════════════════
// 11 ядер в 3 категориях. Выбрал ядро → версию → лаунчер сам качает jar (или ставит ядро
// через инсталлер для Forge/NeoForge), принимает eula, пишет server.properties и start.bat.
// ИИ-подсказка: локальный скоринг + «Спросить Джарвиса» для развернутого совета.

const PLUGINS_ICON = Puzzle;
const MODS_ICON = Blocks;
const VANILLA_ICON = Globe;

const CORE_GROUPS: { title: string; icon: typeof Puzzle; cores: { id: string; label: string; hint: string }[] }[] = [
  {
    title: 'Плагины',
    icon: PLUGINS_ICON,
    cores: [
      { id: 'paper', label: 'Paper', hint: 'Стандарт индустрии: быстрый, стабильный, тысячи плагинов. Лучший первый выбор.' },
      { id: 'purpur', label: 'Purpur', hint: 'Форк Paper с сотнями настроек геймплея и максимальной гибкостью для больших серверов.' },
      { id: 'leaf', label: 'Leaf', hint: 'Форк Paper, заточенный на производительность — лучший выбор для слабого железа.' },
      { id: 'spigot', label: 'Spigot', hint: 'Классика с самым старым комьюнити плагинов. Чуть медленнее Paper.' },
      { id: 'folia', label: 'Folia', hint: 'Многопоточный Paper от PaperMC. Огромные миры и 100+ игроков, но не все плагины совместимы.' },
      { id: 'velocity', label: 'Velocity', hint: 'Не игровой сервер, а прокси-хаб: объединяет несколько серверов в одну сеть (лобби → выживание и т.д.).' },
    ],
  },
  {
    title: 'Моды',
    icon: MODS_ICON,
    cores: [
      { id: 'fabric', label: 'Fabric', hint: 'Лёгкий и быстрый мод-лоадер. Идеален для производительности (Sodium, Lithium) и новых версий.' },
      { id: 'quilt', label: 'Quilt', hint: 'Форк Fabric — совместим с Fabric-модами плюс собственные фичи.' },
      { id: 'forge', label: 'Forge', hint: 'Классика модов: огромные сборки, старые версии, самые крупные модпаки.' },
      { id: 'neoforge', label: 'NeoForge', hint: 'Современный форк Forge — большинство новых модов выходят именно здесь (1.20.1+).' },
    ],
  },
  {
    title: 'Ванилла',
    icon: VANILLA_ICON,
    cores: [
      { id: 'vanilla', label: 'Vanilla', hint: 'Официальный сервер Mojang. Чистое выживание без плагинов и модов.' },
    ],
  },
];

const ALL_CORES = CORE_GROUPS.flatMap((g) => g.cores);

const RAM_OPTIONS = [1024, 2048, 4096, 8192];

// ── ИИ-подсказка: 3 вопроса → детерминированный скоринг ──
const GOALS = [
  { id: 'plugins', label: 'Плагины (приваты, магазин, миниигры)' },
  { id: 'mods', label: 'Моды (сборка модов)' },
  { id: 'survival', label: 'Чистое выживание с друзьями' },
  { id: 'proxy', label: 'Хаб/прокси на несколько серверов' },
];
const PLAYER_OPTS = [
  { id: 'small', label: 'До 10' },
  { id: 'mid', label: '10–50' },
  { id: 'big', label: '50+' },
];
const HW_OPTS = [
  { id: 'weak', label: 'Слабое (старый CPU, мало RAM)' },
  { id: 'mid', label: 'Среднее' },
  { id: 'power', label: 'Мощное' },
];

function recommendCore(goal: string, players: string, hw: string): { core: string; why: string } | null {
  if (!goal || !players || !hw) return null;
  if (goal === 'proxy') {
    return { core: 'velocity', why: 'Velocity — современный прокси: держит тысячи подключений, лобби/миры переключаются без перезахода.' };
  }
  if (goal === 'mods') {
    if (hw === 'weak') {
      return { core: 'fabric', why: 'Fabric — самый лёгкий мод-лоадер: на слабом железе даёт лучший FPS/TPS, а Sodium/Lithium вытащат почти любой ноутбук.' };
    }
    return { core: 'neoforge', why: 'NeoForge — куда сейчас выходит большинство новых модов. Для гигантских старых модпаков (RLCraft и т.п.) возьмите Forge.' };
  }
  if (goal === 'survival') {
    if (players === 'small') {
      return { core: 'vanilla', why: 'На пару друзей хватит официального Vanilla-сервера: минимум лишнего, максимум аутентичности.' };
    }
    return { core: 'paper', why: 'Paper: чистое выживание + в один клик плагины защиты территорий и анти-грифа, когда друзей станет больше.' };
  }
  // plugins
  if (hw === 'weak') {
    return { core: 'leaf', why: 'Leaf — форк Paper с максимальной оптимизацией: на слабом железе держит TPS заметно лучше.' };
  }
  if (players === 'big') {
    return { core: 'purpur', why: 'Purpur: сотни настроек геймплея и проверенная стабильность под нагрузкой в 50+ игроков.' };
  }
  return { core: 'paper', why: 'Paper — золотая середина: скорость, стабильность и самый большой выбор плагинов.' };
}

const displayVersion = (v: string) => (v.includes('|') ? v.replace('|', ' · ') : v);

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

  // ИИ-подсказка
  const [goal, setGoal] = useState('');
  const [players, setPlayers] = useState('');
  const [hw, setHw] = useState('');
  const [jarvisBusy, setJarvisBusy] = useState(false);
  const [jarvisReply, setJarvisReply] = useState('');
  const [jarvisError, setJarvisError] = useState('');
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
      const name = serverName.trim() || `${ALL_CORES.find((c) => c.id === core)?.label || core} ${displayVersion(gameVersion)}`;
      const r = await api?.localServerCreate?.({
        name, core, gameVersion, ramMb: ram,
        gamePath: settings.gamePath || '', javaFlavor: settings.javaFlavor || 'graalvm', javaPath: settings.javaPath || '',
      });
      if (r?.success) {
        setCreateResult({ ok: true, text: `Сервер «${name}» готов: ядро установлено, eula принята, start.bat создан. Жмите «Запуск».` });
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

  // ── ИИ-подсказка: локальный скоринг + Джарвис ──
  const advice = recommendCore(goal, players, hw);

  const askJarvis = async () => {
    setJarvisBusy(true);
    setJarvisReply('');
    setJarvisError('');
    try {
      const api = (window as any).electronAPI;
      const coresList = ALL_CORES.map((c) => `${c.label} — ${c.hint}`).join('\n');
      const prompt = [
        'Я владелец сервера Minecraft, помоги выбрать ядро сервера. Доступные ядра в лаунчере VerteX:',
        coresList,
        '',
        `Мои ответы: цель — ${GOALS.find((g) => g.id === goal)?.label || 'не указана'}; игроков — ${PLAYER_OPTS.find((p) => p.id === players)?.label || 'не указано'}; железо — ${HW_OPTS.find((h) => h.id === hw)?.label || 'не указано'}.`,
        'Ответь коротко (3-5 предложений): какое ядро выбрать и почему, одним вариантом + запасной вариант. Обращайся ко мне «сэр».',
      ].join('\n');
      const reply = await api?.jarvisChat?.([{ role: 'user', content: prompt }]);
      setJarvisReply(String(reply || '').trim() || 'Джарвис молчит — попробуйте ещё раз.');
    } catch (e: any) {
      setJarvisError(e?.message || String(e));
    }
    setJarvisBusy(false);
  };

  const activeCore = ALL_CORES.find((c) => c.id === core)!;
  const isInstallerCore = core === 'forge' || core === 'neoforge';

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
              11 ядер на выбор — лаунчер сам скачает ядро, примет eula и создаст start.bat.
              Друзья смогут подключиться по вашему IP (для интернета откройте порт 25565).
            </p>
          </div>
        </header>

        {/* ИИ-подсказка */}
        <section className="bg-launcher-surface border border-launcher-primary/25 rounded-xl p-5 space-y-4">
          <h2 className="text-sm font-semibold flex items-center gap-2">
            <Sparkles className="w-4 h-4 text-launcher-primary" /> Не знаете, что выбрать? Ответьте на 3 вопроса
          </h2>
          <div className="grid grid-cols-1 md:grid-cols-3 gap-3">
            <div>
              <label className="block text-xs text-launcher-muted mb-1.5">Цель сервера</label>
              <select value={goal} onChange={(e) => setGoal(e.target.value)} className="bg-launcher-elevated border border-launcher-border rounded-lg px-3 py-2 text-sm w-full">
                <option value="">— выберите —</option>
                {GOALS.map((g) => <option key={g.id} value={g.id}>{g.label}</option>)}
              </select>
            </div>
            <div>
              <label className="block text-xs text-launcher-muted mb-1.5">Игроков</label>
              <select value={players} onChange={(e) => setPlayers(e.target.value)} className="bg-launcher-elevated border border-launcher-border rounded-lg px-3 py-2 text-sm w-full">
                <option value="">— выберите —</option>
                {PLAYER_OPTS.map((p) => <option key={p.id} value={p.id}>{p.label}</option>)}
              </select>
            </div>
            <div>
              <label className="block text-xs text-launcher-muted mb-1.5">Железо</label>
              <select value={hw} onChange={(e) => setHw(e.target.value)} className="bg-launcher-elevated border border-launcher-border rounded-lg px-3 py-2 text-sm w-full">
                <option value="">— выберите —</option>
                {HW_OPTS.map((h) => <option key={h.id} value={h.id}>{h.label}</option>)}
              </select>
            </div>
          </div>

          {advice && (
            <div className="flex flex-wrap items-center gap-3 bg-launcher-primary/10 border border-launcher-primary/30 rounded-lg p-3">
              <div className="flex-1 min-w-[220px]">
                <p className="text-sm font-semibold text-launcher-primary">
                  Рекомендация: {ALL_CORES.find((c) => c.id === advice.core)?.label || advice.core}
                </p>
                <p className="text-xs text-launcher-muted mt-0.5">{advice.why}</p>
              </div>
              <button
                onClick={() => setCore(advice.core)}
                className="px-4 py-2 rounded-lg bg-launcher-primary text-launcher-bg font-semibold text-xs hover:brightness-110"
              >
                Выбрать
              </button>
            </div>
          )}

          <div className="space-y-2">
            <button
              onClick={askJarvis}
              disabled={jarvisBusy}
              className="flex items-center gap-2 px-4 py-2 rounded-lg border border-launcher-border text-sm hover:border-launcher-primary/50 disabled:opacity-50"
            >
              {jarvisBusy ? <Loader2 className="w-4 h-4 animate-spin" /> : <Bot className="w-4 h-4 text-launcher-primary" />}
              {jarvisBusy ? 'Джарвис думает…' : 'Спросить Джарвиса'}
            </button>
            {jarvisReply && (
              <div className="bg-launcher-elevated border border-launcher-border rounded-lg p-3 text-sm whitespace-pre-wrap">
                {jarvisReply}
              </div>
            )}
            {jarvisError && (
              <p className="text-xs text-launcher-danger flex items-center gap-1.5"><XCircle className="w-3.5 h-3.5" /> {jarvisError}</p>
            )}
          </div>
        </section>

        {/* Создание */}
        <section className="bg-launcher-surface border border-launcher-border rounded-xl p-5 space-y-4">
          <h2 className="text-sm font-semibold flex items-center gap-2"><Download className="w-4 h-4 text-launcher-primary" /> Создать сервер</h2>

          {CORE_GROUPS.map((group) => {
            const GroupIcon = group.icon;
            return (
              <div key={group.title}>
                <p className="text-xs text-launcher-muted mb-1.5 flex items-center gap-1.5">
                  <GroupIcon className="w-3.5 h-3.5 text-launcher-primary/70" /> {group.title}
                </p>
                <div className="grid grid-cols-2 md:grid-cols-6 gap-2">
                  {group.cores.map((c) => (
                    <button
                      key={c.id}
                      onClick={() => setCore(c.id)}
                      title={c.hint}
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
              </div>
            );
          })}
          <p className="text-xs text-launcher-muted">{activeCore.hint}</p>

          <div className="flex flex-wrap items-end gap-4">
            <div className="min-w-[200px]">
              <label className="block text-xs text-launcher-muted mb-1.5">Версия Minecraft</label>
              <select
                value={gameVersion}
                onChange={(e) => setGameVersion(e.target.value)}
                disabled={versionsLoading || !versions.length}
                className="bg-launcher-elevated border border-launcher-border rounded-lg px-3 py-2 text-sm w-full"
              >
                {versionsLoading && <option>загрузка…</option>}
                {!versionsLoading && !versions.length && <option value="">нет версий</option>}
                {versions.map((v) => <option key={v} value={v}>{displayVersion(v)}</option>)}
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
              {creating ? <><Loader2 className="w-4 h-4 animate-spin" /> Устанавливаю ядро…</> : <><Download className="w-4 h-4" /> Создать</>}
            </button>
          </div>

          {isInstallerCore && (
            <p className="text-xs text-amber-400/90 flex items-center gap-1.5">
              <Sparkles className="w-3.5 h-3.5" />
              {activeCore.label} ставится через официальный инсталлер: лаунчер сам запустит его и скачает библиотеки — это займёт несколько минут. Прогресс виден в консоли сервера.
            </p>
          )}

          {versionsError && <p className="text-xs text-launcher-danger flex items-center gap-1.5"><XCircle className="w-3.5 h-3.5" /> {versionsError}</p>}
          {createResult && (
            <p className={`text-xs flex items-center gap-1.5 ${createResult.ok ? 'text-green-400' : 'text-launcher-danger'}`}>
              {createResult.ok ? <CheckCircle2 className="w-3.5 h-3.5" /> : <XCircle className="w-3.5 h-3.5" />} {createResult.text}
            </p>
          )}
          <p className="text-[11px] text-launcher-muted">
            Что лаунчер делает сам: скачивает ядро (для Forge/NeoForge — запускает официальный инсталлер) → создаёт eula.txt (принимаем за вас) →
            server.properties (онлайн-режим выключен — заходить можно с этого лаунчера) → start.bat с выбранной RAM и нужной Java.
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
                    {s.coreLabel || s.core} · {displayVersion(s.gameVersion)} · сборка {s.build || '—'} · {(s.ramMb / 1024).toFixed(0)} ГБ RAM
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
