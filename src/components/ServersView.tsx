import { useState, useEffect, useCallback, useRef } from 'react';
import { useAuth } from '@/hooks/useAuth';
import {
  Globe, RefreshCw, Play, Star, StarOff, Loader2, Signal, SignalHigh, SignalLow,
  Search, Plus, Users, ServerCog, Zap,
} from 'lucide-react';

// ═══════════════════ БРАУЗЕР СЕРВЕРОВ (фаза 19) ═══════════════════
// Поиск по публичным мониторингам + свои серверы + пинг + запуск
// сразу на сервер через --quickPlayMultiplayer (MC 1.20+).

interface MonitorServer {
  id: string; name: string; address: string; online: boolean;
  players: number; max: number; iconUrl: string;
}
interface Favorite { name: string; address: string; addedAt: string; }
interface PingResult {
  online?: boolean; latencyMs?: number; motd?: string;
  players?: { online: number; max: number }; version?: string;
  icon?: string | null; error?: string;
}

const MC_VERSIONS_STORAGE = 'vertex-installed-versions';
const LAST_PLAYED_KEY = 'vertex-last-played';
const QUICK_NOTE = 'Быстрый вход работает на версиях 1.20+. На более старых игра просто откроется — сервер добавьте в игре.';

interface InstalledMCVersion { version: string; loader: string; folderName: string; installedAt: string; }

function getInstalledMcVersions(): InstalledMCVersion[] {
  try {
    const raw = localStorage.getItem(MC_VERSIONS_STORAGE);
    return raw ? (JSON.parse(raw) as InstalledMCVersion[]) : [];
  } catch { return []; }
}

function readLauncherSettings() {
  try {
    const raw = localStorage.getItem('vertex-launcher-settings');
    if (!raw) return { memoryMb: 4096, javaFlavor: 'graalvm', javaPath: '', javaArgs: '', gamePath: '' };
    return JSON.parse(raw);
  } catch { return { memoryMb: 4096, javaFlavor: 'graalvm', javaPath: '', javaArgs: '', gamePath: '' }; }
}

function SignalIcon({ ms }: { ms: number }) {
  if (ms < 80) return <SignalHigh className="w-4 h-4 text-green-400" />;
  if (ms < 200) return <Signal className="w-4 h-4 text-amber-400" />;
  return <SignalLow className="w-4 h-4 text-launcher-danger" />;
}

export function ServersView({ auth }: { auth: ReturnType<typeof useAuth> }) {
  const [query, setQuery] = useState('');
  const [servers, setServers] = useState<MonitorServer[]>([]);
  const [searching, setSearching] = useState(false);
  const [searchError, setSearchError] = useState('');
  const [favorites, setFavorites] = useState<Favorite[]>([]);
  const [favPings, setFavPings] = useState<Record<string, PingResult>>({});
  const [monitorPings, setMonitorPings] = useState<Record<string, PingResult>>({});
  const [pinging, setPinging] = useState<Record<string, boolean>>({});
  const [addName, setAddName] = useState('');
  const [addAddress, setAddAddress] = useState('');
  const [addError, setAddError] = useState('');
  const [launchingAddr, setLaunchingAddr] = useState<string | null>(null);
  const [launchError, setLaunchError] = useState('');
  const [installedVersions, setInstalledVersions] = useState<InstalledMCVersion[]>(getInstalledMcVersions());
  const [selectedVersion, setSelectedVersion] = useState<string>(() => {
    const last = localStorage.getItem(LAST_PLAYED_KEY);
    return last || '';
  });
  const searchTimer = useRef<ReturnType<typeof setTimeout> | null>(null);

  const displayName = auth.session ? (auth.profile?.username ?? 'Игрок') : 'Игрок';

  const loadFavorites = useCallback(async () => {
    try {
      const api = (window as any).electronAPI;
      const list = await api?.serverFavoritesGet?.();
      setFavorites(Array.isArray(list) ? list : []);
    } catch { /* нет бэкенда (веб-режим) */ }
  }, []);

  const runMonitorSearch = useCallback(async (q: string) => {
    setSearching(true);
    setSearchError('');
    try {
      const api = (window as any).electronAPI;
      const r = await api?.serverMonitorSearch?.({ query: q });
      setServers(r?.servers || []);
      if (r && !r.success) setSearchError(r.error || 'не удалось получить список');
    } catch (e: any) {
      setSearchError(e?.message || String(e));
    }
    setSearching(false);
  }, []);

  useEffect(() => {
    loadFavorites();
    runMonitorSearch('');
  }, [loadFavorites, runMonitorSearch]);

  useEffect(() => {
    if (searchTimer.current) clearTimeout(searchTimer.current);
    searchTimer.current = setTimeout(() => { runMonitorSearch(query); }, 500);
    return () => { if (searchTimer.current) clearTimeout(searchTimer.current); };
  }, [query, runMonitorSearch]);

  const doPing = async (address: string, isFav: boolean) => {
    setPinging((p) => ({ ...p, [address]: true }));
    try {
      const api = (window as any).electronAPI;
      const r: PingResult = await api?.serverPing?.({ address });
      if (isFav) setFavPings((p) => ({ ...p, [address]: r })); else setMonitorPings((p) => ({ ...p, [address]: r }));
    } catch { /* сеть */ }
    setPinging((p) => ({ ...p, [address]: false }));
  };

  const doAddFavorite = async () => {
    setAddError('');
    try {
      const api = (window as any).electronAPI;
      const r = await api?.serverFavoritesAdd?.({ name: addName, address: addAddress });
      if (r && !r.success) { setAddError(r.error || 'ошибка'); return; }
      setAddName(''); setAddAddress('');
      setFavorites(r.favorites || []);
    } catch (e: any) { setAddError(e?.message || String(e)); }
  };

  const doRemoveFavorite = async (address: string) => {
    try {
      const api = (window as any).electronAPI;
      const r = await api?.serverFavoritesRemove?.({ address });
      setFavorites(r?.favorites || []);
    } catch { /* */ }
  };

  const isFavorite = (address: string) => favorites.some((f) => f.address === address);

  const doPlay = async (address: string) => {
    setLaunchingAddr(address);
    setLaunchError('');
    try {
      const versions = getInstalledMcVersions();
      let mcVersion: string; let loader = 'vanilla'; let loaderVersion: string | undefined;
      if (selectedVersion && selectedVersion.includes('|')) {
        const parts = selectedVersion.split('|');
        mcVersion = parts[0]; loader = (parts[1] || 'vanilla').toLowerCase();
      } else if (versions.length > 0) {
        mcVersion = versions[0].version; loader = versions[0].loader.toLowerCase();
      } else {
        setLaunchError('Сначала установите версию игры во вкладке «Играть».');
        setLaunchingAddr(null);
        return;
      }
      if (loader === 'fabric') {
        loaderVersion = '0.16.5';
        if (mcVersion.startsWith('1.12') || mcVersion.startsWith('1.16')) loaderVersion = '0.15.11';
      }
      const settings = readLauncherSettings();
      const api = (window as any).electronAPI;
      const result = await api.launchMinecraft({
        version: mcVersion, username: displayName,
        memory: settings.memoryMb || 4096,
        loader, loaderVersion,
        javaPath: settings.javaPath, javaFlavor: settings.javaFlavor || 'graalvm', javaArgs: settings.javaArgs,
        gamePath: settings.gamePath,
        serverAddress: address,
      });
      if (!result.success) setLaunchError(result.error || 'не удалось запустить игру');
    } catch (e: any) {
      setLaunchError(e?.message || String(e));
    }
    setLaunchingAddr(null);
  };

  const versionOptions = installedVersions.map((v) => `${v.version}|${v.loader}`);

  const renderPingLine = (p: PingResult | undefined, addr: string, busy: boolean) => {
    if (busy) return <span className="text-xs text-launcher-muted flex items-center gap-1"><Loader2 className="w-3 h-3 animate-spin" /> пинг…</span>;
    if (!p) return null;
    if (!p.online) return <span className="text-xs text-launcher-danger">оффлайн{p.error ? ` · ${p.error}` : ''}</span>;
    return (
      <span className="text-xs text-launcher-muted flex items-center gap-1.5">
        <SignalIcon ms={p.latencyMs || 999} /> {p.latencyMs}мс · {p.version} · {p.players?.online}/{p.players?.max}
      </span>
    );
  };

  const PlayButton = ({ address }: { address: string }) => (
    <button
      onClick={() => doPlay(address)}
      disabled={launchingAddr !== null}
      className="flex items-center gap-1.5 px-3 py-1.5 rounded-lg bg-launcher-primary text-launcher-bg text-xs font-semibold hover:brightness-110 disabled:opacity-50"
      title={QUICK_NOTE}
    >
      {launchingAddr === address ? <Loader2 className="w-3.5 h-3.5 animate-spin" /> : <Play className="w-3.5 h-3.5" />}
      Играть
    </button>
  );

  const PingButton = ({ address, isFav }: { address: string; isFav: boolean }) => (
    <button
      onClick={() => doPing(address, isFav)}
      disabled={pinging[address]}
      className="flex items-center gap-1.5 px-3 py-1.5 rounded-lg border border-launcher-border text-xs hover:border-launcher-primary/50 disabled:opacity-50"
    >
      <Zap className="w-3.5 h-3.5" /> Пинг
    </button>
  );

  const FavButton = ({ address, name }: { address: string; name: string }) => {
    const fav = isFavorite(address);
    return (
      <button
        onClick={() => (fav ? doRemoveFavorite(address) : doAddFavoriteExternal(name, address))}
        className="p-2 rounded-lg border border-launcher-border hover:border-launcher-primary/50"
        title={fav ? 'Убрать из избранного' : 'В избранное'}
      >
        {fav ? <Star className="w-4 h-4 text-amber-400" fill="currentColor" /> : <StarOff className="w-4 h-4 text-launcher-muted" />}
      </button>
    );
  };

  const doAddFavoriteExternal = async (name: string, address: string) => {
    try {
      const api = (window as any).electronAPI;
      const r = await api?.serverFavoritesAdd?.({ name, address });
      if (r?.favorites) setFavorites(r.favorites);
    } catch { /* */ }
  };

  return (
    <div className="h-full overflow-y-auto p-6 md:p-10">
      <div className="max-w-4xl mx-auto space-y-6">
        <header className="flex items-start gap-4">
          <div className="w-12 h-12 rounded-xl bg-launcher-primary/15 border border-launcher-primary/30 flex items-center justify-center shrink-0">
            <Globe className="w-6 h-6 text-launcher-primary" />
          </div>
          <div>
            <h1 className="text-2xl font-bold font-display">Серверы</h1>
            <p className="text-launcher-muted text-sm mt-1">
              Публичные серверы со всего мира — ищите по названию или режиму (anarchy, skyblock, выживание).
              Кнопка «Играть» запустит игру и сразу подключит к серверу.
            </p>
          </div>
        </header>

        {/* Выбор версии для запуска */}
        <section className="bg-launcher-surface border border-launcher-border rounded-xl p-4 flex flex-wrap items-center gap-3">
          <ServerCog className="w-4 h-4 text-launcher-muted" />
          <span className="text-xs text-launcher-muted">Запускать через:</span>
          {versionOptions.length > 0 ? (
            <select
              value={selectedVersion}
              onChange={(e) => setSelectedVersion(e.target.value)}
              className="bg-launcher-elevated border border-launcher-border rounded-lg px-3 py-1.5 text-sm"
            >
              <option value="">первая установленная</option>
              {versionOptions.map((v) => (
                <option key={v} value={v}>{v.replace('|', ' · ')}</option>
              ))}
            </select>
          ) : (
            <span className="text-xs text-launcher-danger">нет установленных версий — установите во вкладке «Играть»</span>
          )}
        </section>

        {launchError && (
          <div className="bg-launcher-danger/10 border border-launcher-danger/30 rounded-xl p-4 text-launcher-danger text-sm">{launchError}</div>
        )}

        {/* Избранное */}
        <section className="bg-launcher-surface border border-launcher-border rounded-xl p-5">
          <h2 className="text-sm font-semibold mb-3 flex items-center gap-2"><Star className="w-4 h-4 text-amber-400" /> Мои серверы</h2>
          <div className="flex flex-wrap gap-2 mb-4">
            <input
              value={addName} onChange={(e) => setAddName(e.target.value)}
              placeholder="Название (необязательно)"
              className="flex-1 min-w-[160px] bg-launcher-elevated border border-launcher-border rounded-lg px-3 py-2 text-sm"
            />
            <input
              value={addAddress} onChange={(e) => setAddAddress(e.target.value)}
              placeholder="IP:порт (например toffi.top или mc.server.ru:25566)"
              className="flex-[2] min-w-[220px] bg-launcher-elevated border border-launcher-border rounded-lg px-3 py-2 text-sm"
              onKeyDown={(e) => { if (e.key === 'Enter') doAddFavorite(); }}
            />
            <button onClick={doAddFavorite} className="flex items-center gap-1.5 px-4 py-2 rounded-lg bg-launcher-primary text-launcher-bg text-sm font-semibold hover:brightness-110">
              <Plus className="w-4 h-4" /> Добавить
            </button>
          </div>
          {addError && <p className="text-xs text-launcher-danger mb-3">{addError}</p>}
          {favorites.length === 0 ? (
            <p className="text-xs text-launcher-muted">Пока пусто. Добавьте IP любимого сервера — или кликните звёздочку на любом из списка ниже.</p>
          ) : (
            <div className="space-y-2">
              {favorites.map((f) => (
                <div key={f.address} className="border border-launcher-border rounded-lg p-3 flex flex-wrap items-center gap-3 bg-launcher-elevated/40">
                  <div className="flex-1 min-w-[180px]">
                    <p className="text-sm font-medium">{f.name}</p>
                    <p className="text-xs text-launcher-muted font-mono">{f.address}</p>
                  </div>
                  {renderPingLine(favPings[f.address], f.address, !!pinging[f.address])}
                  <PingButton address={f.address} isFav />
                  <PlayButton address={f.address} />
                  <button onClick={() => doRemoveFavorite(f.address)} className="p-2 rounded-lg border border-launcher-border hover:border-launcher-danger/50" title="Удалить">
                    <StarOff className="w-4 h-4 text-launcher-muted" />
                  </button>
                </div>
              ))}
            </div>
          )}
        </section>

        {/* Публичный мониторинг */}
        <section className="bg-launcher-surface border border-launcher-border rounded-xl p-5">
          <div className="flex items-center justify-between mb-3">
            <h2 className="text-sm font-semibold flex items-center gap-2"><Globe className="w-4 h-4 text-launcher-primary" /> Публичные серверы</h2>
            <button onClick={() => runMonitorSearch(query)} disabled={searching} className="flex items-center gap-1.5 text-xs text-launcher-muted hover:text-launcher-text">
              <RefreshCw className={`w-3.5 h-3.5 ${searching ? 'animate-spin' : ''}`} /> Обновить
            </button>
          </div>
          <div className="relative mb-4">
            <Search className="w-4 h-4 text-launcher-muted absolute left-3 top-1/2 -translate-y-1/2" />
            <input
              value={query} onChange={(e) => setQuery(e.target.value)}
              placeholder="Поиск: anarchy, skyblock, pvp, выживание…"
              className="w-full bg-launcher-elevated border border-launcher-border rounded-lg pl-9 pr-3 py-2.5 text-sm"
            />
          </div>

          {searchError && <p className="text-xs text-launcher-danger mb-3">{searchError}</p>}

          {searching && servers.length === 0 ? (
            <div className="py-10 flex justify-center"><Loader2 className="w-6 h-6 animate-spin text-launcher-muted" /></div>
          ) : (
            <div className="space-y-2">
              {servers.map((s) => {
                const ping = monitorPings[s.address];
                const shown = ping || (s.online ? { online: true, players: { online: s.players, max: s.max } } : { online: false, error: 'оффлайн' });
                return (
                  <div key={s.id} className="border border-launcher-border rounded-lg p-3 flex flex-wrap items-center gap-3 bg-launcher-elevated/40 hover:border-launcher-primary/30 transition">
                    <img
                      src={s.iconUrl} alt=""
                      className="w-9 h-9 rounded-md bg-launcher-elevated shrink-0"
                      onError={(e) => { (e.target as HTMLImageElement).style.visibility = 'hidden'; }}
                    />
                    <div className="flex-1 min-w-[180px]">
                      <p className="text-sm font-medium">{s.name}</p>
                      <p className="text-xs text-launcher-muted font-mono">{s.address}</p>
                      <p className="text-xs text-launcher-muted flex items-center gap-1.5 mt-0.5">
                        <Users className="w-3 h-3" /> {shown.online ? `${shown.players?.online}/${shown.players?.max}` : 'оффлайн'}
                      </p>
                    </div>
                    {renderPingLine(ping, s.address, !!pinging[s.address])}
                    <PingButton address={s.address} isFav={false} />
                    <PlayButton address={s.address} />
                    <FavButton address={s.address} name={s.name} />
                  </div>
                );
              })}
              {!searching && servers.length === 0 && !searchError && (
                <p className="text-xs text-launcher-muted py-6 text-center">Ничего не найдено — попробуйте другой запрос.</p>
              )}
            </div>
          )}
        </section>
      </div>
    </div>
  );
}
