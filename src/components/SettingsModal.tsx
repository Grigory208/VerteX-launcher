import { useEffect, useState } from 'react';
import { Check, FolderOpen, HardDrive, X, Cpu, MemoryStick, Trash2, AlertTriangle, Bookmark, CloudUpload, CloudDownload, Gamepad2, LogOut, Leaf, Scale, Zap, Snowflake } from 'lucide-react';
import { supabase } from '@/lib/supabase';
import { readFestivePref, writeFestivePref } from '@/lib/festive';

interface SettingsModalProps {
  onClose: () => void;
}

interface LauncherSettings {
  maxStorageGb: number;
  gamePath: string;
  javaFlavor: string;
  javaPath: string;
  memoryMb: number;
  javaArgs: string;
  closeOnPlay: boolean;
}

interface SystemInfo {
  totalMemMb: number;
  freeMemMb: number;
  recommendedRamMb: number;
  diskFreeMb: number | null;
}

interface LaunchProfile {
  id: string;
  name: string;
  memoryMb: number;
  javaArgs: string;
  javaFlavor: string;
  javaPath: string;
}

const PROFILES_KEY = 'vertex-launch-profiles';

function readProfiles(): LaunchProfile[] {
  try {
    const raw = localStorage.getItem(PROFILES_KEY);
    const parsed = raw ? JSON.parse(raw) : [];
    return Array.isArray(parsed) ? parsed : [];
  } catch { return []; }
}

function writeProfiles(profiles: LaunchProfile[]) {
  localStorage.setItem(PROFILES_KEY, JSON.stringify(profiles));
}

const DEFAULT_SETTINGS: LauncherSettings = { maxStorageGb: 50, gamePath: '', javaFlavor: 'graalvm', javaPath: '', memoryMb: 4096, javaArgs: '', closeOnPlay: false };
const SETTINGS_KEY = 'vertex-launcher-settings';

// Фаза 22: пресеты производительности (кнопки-карточки над настройками Java)
const PRESET_WEAK_ARGS = '-XX:+UseG1GC -XX:G1NewSizePercent=20 -XX:G1ReservePercent=20 -XX:MaxGCPauseMillis=50 -XX:G1HeapRegionSize=32M -XX:+UseStringDeduplication';
const PRESET_BALANCED_ARGS = '-XX:+UseG1GC -XX:G1NewSizePercent=20 -XX:G1ReservePercent=20 -XX:MaxGCPauseMillis=50';
const PRESET_FPS_ARGS = '-XX:+UseG1GC -XX:G1NewSizePercent=25 -XX:G1ReservePercent=20 -XX:MaxGCPauseMillis=37 -XX:G1HeapRegionSize=32M';

function readSettings(): LauncherSettings {
  try {
    const saved = localStorage.getItem(SETTINGS_KEY);
    if (!saved) return DEFAULT_SETTINGS;
    const parsed = JSON.parse(saved) as Partial<LauncherSettings>;
    return {
      maxStorageGb: typeof parsed.maxStorageGb === 'number' ? parsed.maxStorageGb : DEFAULT_SETTINGS.maxStorageGb,
      gamePath: typeof parsed.gamePath === 'string' ? parsed.gamePath : DEFAULT_SETTINGS.gamePath,
      javaFlavor: typeof parsed.javaFlavor === 'string' ? parsed.javaFlavor : DEFAULT_SETTINGS.javaFlavor,
      javaPath: typeof parsed.javaPath === 'string' ? parsed.javaPath : DEFAULT_SETTINGS.javaPath,
      memoryMb: typeof parsed.memoryMb === 'number' ? parsed.memoryMb : DEFAULT_SETTINGS.memoryMb,
      javaArgs: typeof parsed.javaArgs === 'string' ? parsed.javaArgs : DEFAULT_SETTINGS.javaArgs,
      closeOnPlay: typeof parsed.closeOnPlay === 'boolean' ? parsed.closeOnPlay : DEFAULT_SETTINGS.closeOnPlay,
    };
  } catch {
    return DEFAULT_SETTINGS;
  }
}

export function SettingsModal({ onClose }: SettingsModalProps) {
  const [settings, setSettings] = useState<LauncherSettings>(DEFAULT_SETTINGS);
  const [saved, setSaved] = useState(false);
  const [systemInfo, setSystemInfo] = useState<SystemInfo | null>(null);
  
  // Состояния для удаления аккаунта
  const [showDelete, setShowDelete] = useState(false);
  const [deleteText, setDeleteText] = useState('');
  const [isDeleting, setIsDeleting] = useState(false);

  // Профили запуска (пресеты RAM / JVM / Java)
  const [profiles, setProfiles] = useState<LaunchProfile[]>([]);
  const [profileName, setProfileName] = useState('');

  // Облачная синхронизация HUD (VertexCore)
  const [hudBusy, setHudBusy] = useState<'' | 'up' | 'down'>('');
  const [hudStatus, setHudStatus] = useState<{ ok: boolean; text: string } | null>(null);

  const electronApi = window.electronAPI;
  // 🎄 Новогодняя тема — визуальная настройка, не связана с launcher-settings.
  const [festive, setFestive] = useState(() => readFestivePref());

  useEffect(() => {
    setSettings(readSettings());
    // Фаза 22: умный RAM. На первом запуске (сохранённых настроек ещё нет)
    // подставляем рекомендованный объём под железо пользователя.
    if (electronApi?.getSystemInfo) {
      electronApi.getSystemInfo({}).then((info) => {
        setSystemInfo(info);
        if (localStorage.getItem(SETTINGS_KEY) === null && info.recommendedRamMb) {
          setSettings((current) => ({ ...current, memoryMb: info.recommendedRamMb }));
        }
      }).catch(() => undefined);
    }
    if (electronApi?.getLauncherSettings) {
      electronApi.getLauncherSettings().then((remote) => {
        // мержим только реально сохранённые поля, чтобы undefined из старых
        // файлов настроек не затирал дефолты и автоподбор RAM
        setSettings((current) => {
          const merged: any = { ...current };
          for (const [key, value] of Object.entries(remote)) {
            if (value !== undefined && value !== null) merged[key] = value;
          }
          return merged;
        });
      }).catch(() => undefined);
    }
  }, [electronApi]);

  const saveSettings = async () => {
    localStorage.setItem(SETTINGS_KEY, JSON.stringify(settings));
    if (electronApi?.saveLauncherSettings) await electronApi.saveLauncherSettings(settings);
    setSaved(true);
    window.setTimeout(() => setSaved(false), 2200);
  };

  // Фаза 22: пресеты производительности
  const applyPreset = (id: 'weak' | 'balanced' | 'fps') => {
    const rec = systemInfo?.recommendedRamMb ?? 4096;
    if (id === 'weak') {
      // Слабое железо: мало RAM, лёгкая Java, экономный GC + закрытие лаунчера при игре
      setSettings((current) => ({ ...current, memoryMb: 2048, javaFlavor: 'temurin', javaArgs: PRESET_WEAK_ARGS, closeOnPlay: true }));
    } else if (id === 'balanced') {
      setSettings((current) => ({ ...current, memoryMb: rec, javaFlavor: 'graalvm', javaArgs: PRESET_BALANCED_ARGS }));
    } else {
      setSettings((current) => ({ ...current, memoryMb: Math.max(rec, 4096), javaFlavor: 'graalvm', javaArgs: PRESET_FPS_ARGS }));
    }
  };

  const activePreset = (() => {
    const rec = systemInfo?.recommendedRamMb ?? 4096;
    if (settings.javaFlavor === 'temurin' && settings.javaArgs === PRESET_WEAK_ARGS && settings.memoryMb <= 2048) return 'weak';
    if (settings.javaFlavor === 'graalvm' && settings.javaArgs === PRESET_BALANCED_ARGS && settings.memoryMb === rec) return 'balanced';
    if (settings.javaFlavor === 'graalvm' && settings.javaArgs === PRESET_FPS_ARGS && settings.memoryMb === Math.max(rec, 4096)) return 'fps';
    return null;
  })();

  const chooseFolder = async () => {
    if (!electronApi?.chooseGameFolder) return;
    const selectedPath = await electronApi.chooseGameFolder();
    if (selectedPath) setSettings((current) => ({ ...current, gamePath: selectedPath }));
  };

  useEffect(() => { setProfiles(readProfiles()); }, []);

  const saveCurrentAsProfile = () => {
    const name = profileName.trim();
    if (!name) return;
    const profile: LaunchProfile = {
      id: `p_${Date.now()}`,
      name,
      memoryMb: settings.memoryMb,
      javaArgs: settings.javaArgs,
      javaFlavor: settings.javaFlavor,
      javaPath: settings.javaPath,
    };
    const next = [...profiles.filter((p) => p.name !== name), profile];
    setProfiles(next);
    writeProfiles(next);
    setProfileName('');
  };

  const applyProfile = (id: string) => {
    const profile = profiles.find((p) => p.id === id);
    if (!profile) return;
    setSettings((current) => ({
      ...current,
      memoryMb: profile.memoryMb,
      javaArgs: profile.javaArgs,
      javaFlavor: profile.javaFlavor,
      javaPath: profile.javaPath,
    }));
  };

  const deleteProfile = (id: string) => {
    const next = profiles.filter((p) => p.id !== id);
    setProfiles(next);
    writeProfiles(next);
  };

  const uploadHudToCloud = async () => {
    if (!electronApi?.readVcoreConfig || hudBusy) return;
    setHudBusy('up');
    setHudStatus(null);
    try {
      const { data: sessionData } = await supabase.auth.getSession();
      const userId = sessionData.session?.user?.id;
      if (!userId) { setHudStatus({ ok: false, text: 'Нужен вход в аккаунт VerteX.' }); return; }

      const res = await electronApi.readVcoreConfig({ gamePath: settings.gamePath });
      if (!res.success) { setHudStatus({ ok: false, text: `Ошибка чтения: ${res.error}` }); return; }
      if (!res.content) { setHudStatus({ ok: false, text: 'HUD-конфиг ещё не создан — запусти игру и настрой панели.' }); return; }

      let config: unknown;
      try { config = JSON.parse(res.content); } catch { setHudStatus({ ok: false, text: 'Файл vertex-core.json повреждён.' }); return; }

      const { error } = await supabase
        .from('hud_settings')
        .upsert({ user_id: userId, config, updated_at: new Date().toISOString() }, { onConflict: 'user_id' });
      if (error) {
        setHudStatus({ ok: false, text: 'Таблица hud_settings недоступна. Примени миграцию 008 в Supabase.' });
      } else {
        setHudStatus({ ok: true, text: 'Настройки HUD загружены в облако.' });
      }
    } catch (err: unknown) {
      setHudStatus({ ok: false, text: `Ошибка: ${err instanceof Error ? err.message : String(err)}` });
    } finally {
      setHudBusy('');
    }
  };

  const downloadHudFromCloud = async () => {
    if (!electronApi?.writeVcoreConfig || hudBusy) return;
    setHudBusy('down');
    setHudStatus(null);
    try {
      const { data: sessionData } = await supabase.auth.getSession();
      const userId = sessionData.session?.user?.id;
      if (!userId) { setHudStatus({ ok: false, text: 'Нужен вход в аккаунт VerteX.' }); return; }

      const { data, error } = await supabase
        .from('hud_settings')
        .select('config')
        .eq('user_id', userId)
        .maybeSingle();
      if (error) { setHudStatus({ ok: false, text: 'Таблица hud_settings недоступна. Примени миграцию 008 в Supabase.' }); return; }
      if (!data?.config) { setHudStatus({ ok: false, text: 'В облаке пока нет сохранённых настроек HUD.' }); return; }

      const res = await electronApi.writeVcoreConfig({ gamePath: settings.gamePath, content: JSON.stringify(data.config, null, 2) });
      if (!res.success) { setHudStatus({ ok: false, text: `Ошибка записи: ${res.error}` }); return; }
      setHudStatus({ ok: true, text: 'Настройки HUD восстановлены из облака — перезапусти игру.' });
    } catch (err: unknown) {
      setHudStatus({ ok: false, text: `Ошибка: ${err instanceof Error ? err.message : String(err)}` });
    } finally {
      setHudBusy('');
    }
  };

  const handleDeleteAccount = async () => {
    if (deleteText !== 'УДАЛИТЬ') return;
    
    setIsDeleting(true);
    try {
      const { error } = await supabase.rpc('delete_user');
      
      if (error) throw error;
      
      alert('Аккаунт успешно удален. До свидания!');
      await supabase.auth.signOut();
      window.location.reload(); // Перезагружаем лаунчер
    } catch (err: any) {
      alert(`Ошибка удаления: ${err.message}`);
    } finally {
      setIsDeleting(false);
    }
  };

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/70 backdrop-blur-sm p-6" onClick={onClose}>
      <div className="w-full max-w-2xl max-h-[calc(100vh-48px)] overflow-y-auto scrollbar-thin bg-launcher-surface border border-launcher-border rounded-2xl shadow-2xl" onClick={(event) => event.stopPropagation()}>
        <div className="flex items-center justify-between p-6 border-b border-launcher-border">
          <div>
            <p className="text-xs uppercase tracking-[0.24em] text-launcher-primary mb-1">Конфигурация</p>
            <h2 className="text-2xl font-bold text-launcher-text font-display">Настройки лаунчера</h2>
          </div>
          <button onClick={onClose} className="p-2 rounded-lg text-launcher-muted hover:text-launcher-text hover:bg-launcher-elevated transition-colors" aria-label="Закрыть настройки">
            <X className="w-5 h-5" />
          </button>
        </div>

        <div className="p-6 space-y-8">
          {/* Секция оформления */}
          <section>
            <div className="flex items-start gap-3 mb-5">
              <div className="p-2 rounded-lg bg-launcher-primary/10 text-launcher-primary"><Snowflake className="w-5 h-5" /></div>
              <div>
                <h3 className="font-display font-bold text-launcher-text">Оформление</h3>
                <p className="text-sm text-launcher-muted mt-1">Внешний вид лаунчера.</p>
              </div>
            </div>
            <button
              type="button"
              onClick={() => { const next = !festive; setFestive(next); writeFestivePref(next); }}
              className="w-full flex items-center justify-between gap-4 bg-launcher-bg border border-launcher-border rounded-lg px-4 py-3 text-left hover:border-launcher-primary/50 transition-colors"
            >
              <span>
                <span className="block text-sm text-launcher-text">🎄 Новогодняя тема</span>
                <span className="block text-xs text-launcher-muted mt-0.5">
                  Снегопад и гирлянда в заголовке окна. С 15 декабря по 14 января включается сама.
                </span>
              </span>
              <span
                className={`relative shrink-0 w-11 h-6 rounded-full transition-colors ${festive ? 'bg-launcher-primary' : 'bg-launcher-border'}`}
                aria-hidden
              >
                <span className={`absolute top-0.5 left-0.5 w-5 h-5 rounded-full bg-white transition-transform ${festive ? 'translate-x-5' : ''}`} />
              </span>
            </button>
          </section>

          {/* Секция с диском */}
          <section>
            <div className="flex items-start gap-3 mb-5">
              <div className="p-2 rounded-lg bg-launcher-primary/10 text-launcher-primary"><HardDrive className="w-5 h-5" /></div>
              <div>
                <h3 className="font-display font-bold text-launcher-text">Место на диске</h3>
                <p className="text-sm text-launcher-muted mt-1">Максимальный размер файлов игры и лаунчера.</p>
              </div>
            </div>
            <div className="flex items-center gap-4">
              <input type="range" min="5" max="250" step="1" value={settings.maxStorageGb} onChange={(event) => setSettings((current) => ({ ...current, maxStorageGb: Number(event.target.value) }))} className="flex-1 accent-launcher-primary" />
              <div className="flex items-center gap-2">
                <input type="number" min="5" max="250" value={settings.maxStorageGb} onChange={(event) => setSettings((current) => ({ ...current, maxStorageGb: Math.min(250, Math.max(5, Number(event.target.value) || 5)) }))} className="w-20 bg-launcher-bg border border-launcher-border rounded-lg px-3 py-2 text-center text-launcher-text focus:border-launcher-primary focus:outline-none" />
                <span className="text-sm text-launcher-muted">ГБ</span>
              </div>
            </div>
          </section>

          {/* Секция с папкой */}
          <section>
            <div className="flex items-start gap-3 mb-5">
              <div className="p-2 rounded-lg bg-launcher-primary/10 text-launcher-primary"><FolderOpen className="w-5 h-5" /></div>
              <div>
                <h3 className="font-display font-bold text-launcher-text">Папка игры</h3>
                <p className="text-sm text-launcher-muted mt-1">Здесь будут храниться версии Minecraft и файлы лаунчера.</p>
              </div>
            </div>
            <div className="flex gap-3">
              <input value={settings.gamePath || 'Использовать папку приложения'} readOnly className="flex-1 min-w-0 bg-launcher-bg border border-launcher-border rounded-lg px-4 py-2.5 text-sm text-launcher-text" />
              <button onClick={chooseFolder} disabled={!electronApi?.chooseGameFolder} className="px-4 py-2.5 rounded-lg bg-launcher-elevated text-sm text-launcher-text hover:bg-launcher-border disabled:opacity-40 transition-colors">Выбрать</button>
            </div>
            {systemInfo?.diskFreeMb != null && (
              <p className={`text-xs mt-2 ${systemInfo.diskFreeMb < 1536 ? 'text-launcher-danger' : systemInfo.diskFreeMb < 5120 ? 'text-launcher-warning' : 'text-launcher-muted'}`}>
                Свободно на диске: {(systemInfo.diskFreeMb / 1024).toFixed(1)} ГБ{systemInfo.diskFreeMb < 1536 ? ' — мало для версий, модов и сохранений' : ''}
              </p>
            )}
          </section>

          {/* Секция запуска игры */}
          <section>
            <div className="flex items-start gap-3 mb-5">
              <div className="p-2 rounded-lg bg-launcher-primary/10 text-launcher-primary"><LogOut className="w-5 h-5" /></div>
              <div>
                <h3 className="font-display font-bold text-launcher-text">Запуск игры</h3>
                <p className="text-sm text-launcher-muted mt-1">Поведение лаунчера после старта Minecraft.</p>
              </div>
            </div>
            <button
              type="button"
              onClick={() => setSettings((current) => ({ ...current, closeOnPlay: !current.closeOnPlay }))}
              className="w-full flex items-center justify-between gap-4 bg-launcher-bg border border-launcher-border rounded-lg px-4 py-3 text-left hover:border-launcher-primary/50 transition-colors"
            >
              <span>
                <span className="block text-sm text-launcher-text">Закрывать лаунчер при запуске игры</span>
                <span className="block text-xs text-launcher-muted mt-0.5">
                  Minecraft работает как отдельный процесс, лаунчер полностью выходит и освобождает ОЗУ. Если игра упадёт при старте — лаунчер останется открытым с ошибкой.
                </span>
              </span>
              <span
                className={`relative shrink-0 w-11 h-6 rounded-full transition-colors ${settings.closeOnPlay ? 'bg-launcher-primary' : 'bg-launcher-border'}`}
                aria-hidden
              >
                <span className={`absolute top-0.5 left-0.5 w-5 h-5 rounded-full bg-white transition-transform ${settings.closeOnPlay ? 'translate-x-5' : ''}`} />
              </span>
            </button>
          </section>

          {/* Секция Java и памяти */}
          <section>
            <div className="flex items-start gap-3 mb-5">
              <div className="p-2 rounded-lg bg-launcher-primary/10 text-launcher-primary"><Cpu className="w-5 h-5" /></div>
              <div>
                <h3 className="font-display font-bold text-launcher-text">Java и память</h3>
                <p className="text-sm text-launcher-muted mt-1">Настройка JVM и оперативной памяти для запуска Minecraft.</p>
              </div>
            </div>
            {/* Пресеты производительности */}
            <div className="grid grid-cols-1 sm:grid-cols-3 gap-3 mb-5">
              {([
                { id: 'weak' as const, icon: Leaf, title: 'Слабое железо', desc: `2 ГБ · Temurin · экономный GC${systemInfo ? ' · закрытие лаунчера' : ''}`, tile: 'bg-emerald-500/10 text-emerald-400' },
                { id: 'balanced' as const, icon: Scale, title: 'Сбалансированный', desc: `${systemInfo?.recommendedRamMb ?? 4096} МБ · GraalVM · мягкий G1`, tile: 'bg-launcher-primary/10 text-launcher-primary' },
                { id: 'fps' as const, icon: Zap, title: 'Максимум FPS', desc: `${Math.max(systemInfo?.recommendedRamMb ?? 4096, 4096)} МБ · GraalVM · агрессивный G1`, tile: 'bg-amber-500/10 text-amber-400' },
              ]).map((preset) => {
                const Icon = preset.icon;
                const active = activePreset === preset.id;
                return (
                  <button
                    key={preset.id}
                    type="button"
                    onClick={() => applyPreset(preset.id)}
                    className={`text-left rounded-xl border px-4 py-3.5 transition-all duration-200 ${active ? 'border-launcher-primary bg-launcher-primary/10 ring-1 ring-launcher-primary/40' : 'bg-launcher-bg border-launcher-border hover:border-launcher-primary/40 hover:-translate-y-0.5'}`}
                  >
                    <div className="flex items-center gap-2.5 mb-1.5">
                      <span className={`p-1.5 rounded-lg ${preset.tile}`}><Icon className="w-4 h-4" /></span>
                      <span className="text-sm font-bold text-launcher-text">{preset.title}</span>
                      {active && <Check className="w-4 h-4 text-launcher-primary ml-auto flex-shrink-0" />}
                    </div>
                    <p className="text-xs text-launcher-muted">{preset.desc}</p>
                  </button>
                );
              })}
            </div>
            <div className="space-y-4">
              <div>
                <label className="block text-xs text-launcher-muted mb-1.5 uppercase tracking-wide">Тип Java</label>
                <select value={settings.javaFlavor || 'graalvm'} onChange={(event) => setSettings((current) => ({ ...current, javaFlavor: event.target.value }))} className="w-full bg-launcher-bg border border-launcher-border rounded-lg px-4 py-2.5 text-sm text-launcher-text focus:border-launcher-primary focus:outline-none">
                  <option value="graalvm">🎮 Игровая Java (GraalVM) — авто, скачается сама (быстрее запуск, меньше фризов)</option>
                  <option value="temurin">☕ Обычная Java (Temurin) — авто, скачается сама</option>
                  <option value="system">🖥 Системная Java (установленная в Windows)</option>
                </select>
                <p className="text-xs text-launcher-muted mt-1">Нужная версия (8/16/17/21) подберётся автоматически под версию Minecraft.</p>
              </div>
              <div>
                <label className="block text-xs text-launcher-muted mb-1.5 uppercase tracking-wide">Свой путь к Java (необязательно, приоритет над авто)</label>
                <input type="text" value={settings.javaPath} onChange={(event) => setSettings((current) => ({ ...current, javaPath: event.target.value }))} className="w-full bg-launcher-bg border border-launcher-border rounded-lg px-4 py-2.5 text-sm text-launcher-text focus:border-launcher-primary focus:outline-none transition-colors font-mono" placeholder="Например: C:\\Program Files\\Java\\jdk-21\\bin\\javaw.exe" />
              </div>
              <div>
                <div className="flex items-center justify-between mb-1.5">
                  <label className="flex items-center gap-2 text-xs text-launcher-muted uppercase tracking-wide">
                    <MemoryStick className="w-3.5 h-3.5" /> Выделяемая память
                    {systemInfo && <span className="normal-case tracking-normal">· всего {Math.round(systemInfo.totalMemMb / 1024)} ГБ, рекомендуется {systemInfo.recommendedRamMb} МБ</span>}
                  </label>
                  {systemInfo && (
                    <button type="button" onClick={() => setSettings((current) => ({ ...current, memoryMb: systemInfo.recommendedRamMb }))} className="text-xs px-2.5 py-1 rounded-md bg-launcher-elevated hover:bg-launcher-border text-launcher-text transition-colors">Авто</button>
                  )}
                </div>
                <div className="flex items-center gap-4">
                  <input type="range" min="1024" max="16384" step="512" value={settings.memoryMb} onChange={(event) => setSettings((current) => ({ ...current, memoryMb: Number(event.target.value) }))} className="flex-1 accent-launcher-primary" />
                  <div className="flex items-center gap-2">
                    <input type="number" min="1024" max="16384" step="512" value={settings.memoryMb} onChange={(event) => setSettings((current) => ({ ...current, memoryMb: Math.min(16384, Math.max(1024, Number(event.target.value) || 1024)) }))} className="w-24 bg-launcher-bg border border-launcher-border rounded-lg px-3 py-2 text-center text-launcher-text focus:border-launcher-primary focus:outline-none" />
                    <span className="text-sm text-launcher-muted">МБ</span>
                  </div>
                </div>
              </div>
              <div>
                <label className="block text-xs text-launcher-muted mb-1.5 uppercase tracking-wide">Доп. JVM аргументы</label>
                <input type="text" value={settings.javaArgs} onChange={(event) => setSettings((current) => ({ ...current, javaArgs: event.target.value }))} className="w-full bg-launcher-bg border border-launcher-border rounded-lg px-4 py-2.5 text-sm text-launcher-text focus:border-launcher-primary focus:outline-none transition-colors font-mono" placeholder="-XX:+UseG1GC" />
              </div>
            </div>
          </section>

          {/* Секция профилей запуска */}
          <section>
            <div className="flex items-start gap-3 mb-5">
              <div className="p-2 rounded-lg bg-launcher-primary/10 text-launcher-primary"><Bookmark className="w-5 h-5" /></div>
              <div>
                <h3 className="font-display font-bold text-launcher-text">Профили запуска</h3>
                <p className="text-sm text-launcher-muted mt-1">Пресеты памяти и JVM-аргументов: «PvP 4 ГБ», «Моды 8 ГБ» — переключение одним кликом.</p>
              </div>
            </div>
            {profiles.length > 0 && (
              <div className="space-y-2 mb-4">
                {profiles.map((profile) => (
                  <div key={profile.id} className="flex items-center justify-between bg-launcher-bg border border-launcher-border rounded-lg px-4 py-2.5">
                    <div className="min-w-0">
                      <p className="text-sm font-bold text-launcher-text truncate">{profile.name}</p>
                      <p className="text-xs text-launcher-muted truncate">{profile.memoryMb} МБ · {profile.javaFlavor}{profile.javaArgs ? ` · ${profile.javaArgs}` : ''}</p>
                    </div>
                    <div className="flex items-center gap-2 flex-shrink-0 ml-3">
                      <button onClick={() => applyProfile(profile.id)} className="px-3 py-1.5 rounded-lg bg-launcher-primary/10 text-launcher-primary text-xs font-bold hover:bg-launcher-primary/20 transition-colors">Применить</button>
                      <button onClick={() => deleteProfile(profile.id)} className="p-1.5 rounded-lg text-launcher-danger hover:bg-launcher-danger/20 transition-colors" title="Удалить профиль">
                        <Trash2 className="w-4 h-4" />
                      </button>
                    </div>
                  </div>
                ))}
              </div>
            )}
            <div className="flex gap-3">
              <input
                type="text"
                value={profileName}
                onChange={(event) => setProfileName(event.target.value)}
                onKeyDown={(event) => { if (event.key === 'Enter') saveCurrentAsProfile(); }}
                className="flex-1 min-w-0 bg-launcher-bg border border-launcher-border rounded-lg px-4 py-2.5 text-sm text-launcher-text focus:border-launcher-primary focus:outline-none transition-colors"
                placeholder="Название профиля (сохранит текущие RAM/JVM/Java)"
              />
              <button onClick={saveCurrentAsProfile} disabled={!profileName.trim()} className="px-4 py-2.5 rounded-lg bg-launcher-elevated text-sm text-launcher-text hover:bg-launcher-border disabled:opacity-40 transition-colors flex items-center gap-2 flex-shrink-0">
                <Check className="w-4 h-4" /> Сохранить
              </button>
            </div>
          </section>

          {/* Секция VertexCore HUD — облачная синхронизация */}
          {electronApi?.readVcoreConfig && (
            <section>
              <div className="flex items-start gap-3 mb-5">
                <div className="p-2 rounded-lg bg-launcher-primary/10 text-launcher-primary"><Gamepad2 className="w-5 h-5" /></div>
                <div>
                  <h3 className="font-display font-bold text-launcher-text">VertexCore HUD — облако</h3>
                  <p className="text-sm text-launcher-muted mt-1">Тумблеры и позиции панелей (правый Shift в игре) хранятся в аккаунте VerteX и переносятся на другой ПК.</p>
                </div>
              </div>
              <div className="flex gap-3">
                <button onClick={uploadHudToCloud} disabled={hudBusy !== ''} className="flex-1 py-2.5 rounded-lg bg-launcher-elevated text-sm font-bold text-launcher-text hover:bg-launcher-border disabled:opacity-40 transition-colors flex items-center justify-center gap-2">
                  <CloudUpload className="w-4 h-4" /> {hudBusy === 'up' ? 'Загрузка...' : 'Загрузить в облако'}
                </button>
                <button onClick={downloadHudFromCloud} disabled={hudBusy !== ''} className="flex-1 py-2.5 rounded-lg bg-launcher-elevated text-sm font-bold text-launcher-text hover:bg-launcher-border disabled:opacity-40 transition-colors flex items-center justify-center gap-2">
                  <CloudDownload className="w-4 h-4" /> {hudBusy === 'down' ? 'Загрузка...' : 'Скачать из облака'}
                </button>
              </div>
              {hudStatus && (
                <p className={`mt-3 text-xs animate-fade-in ${hudStatus.ok ? 'text-launcher-primary' : 'text-launcher-danger'}`}>{hudStatus.text}</p>
              )}
            </section>
          )}

          {/* ОПАСНАЯ ЗОНА (УДАЛЕНИЕ) */}
          <section className="border border-launcher-danger/30 rounded-xl p-5 bg-launcher-danger/5">
            <div className="flex items-start gap-3 mb-4">
              <div className="p-2 rounded-lg bg-launcher-danger/20 text-launcher-danger"><AlertTriangle className="w-5 h-5" /></div>
              <div>
                <h3 className="font-display font-bold text-launcher-danger">Опасная зона</h3>
                <p className="text-sm text-launcher-muted mt-1">Удаление аккаунта навсегда сотрет все ваши данные, сборки и скины. Это действие необратимо.</p>
              </div>
            </div>
            
            {!showDelete ? (
              <button 
                onClick={() => setShowDelete(true)}
                className="w-full py-2.5 rounded-lg border border-launcher-danger text-launcher-danger font-bold text-sm hover:bg-launcher-danger/10 transition-colors flex items-center justify-center gap-2"
              >
                <Trash2 className="w-4 h-4" /> Удалить аккаунт
              </button>
            ) : (
              <div className="space-y-3 animate-fade-in">
                <p className="text-sm text-launcher-text font-medium">Для подтверждения напишите слово <span className="font-bold text-launcher-danger select-all">УДАЛИТЬ</span>:</p>
                <input
                  type="text"
                  value={deleteText}
                  onChange={(e) => setDeleteText(e.target.value)}
                  className="w-full bg-launcher-bg border border-launcher-danger/50 rounded-lg px-4 py-2 text-sm text-launcher-text focus:border-launcher-danger focus:outline-none font-mono"
                  placeholder="УДАЛИТЬ"
                />
                <div className="flex gap-2">
                  <button 
                    onClick={() => { setShowDelete(false); setDeleteText(''); }}
                    className="flex-1 py-2 rounded-lg bg-launcher-elevated text-launcher-text text-sm font-bold hover:bg-launcher-border transition-colors"
                  >
                    Отмена
                  </button>
                  <button
                    onClick={handleDeleteAccount}
                    disabled={deleteText !== 'УДАЛИТЬ' || isDeleting}
                    className="flex-1 py-2 rounded-lg bg-launcher-danger text-white text-sm font-bold hover:bg-red-700 disabled:opacity-50 transition-colors"
                  >
                    {isDeleting ? 'Удаление...' : 'Подтвердить'}
                  </button>
                </div>
              </div>
            )}
          </section>

          <div className="flex justify-end pt-2">
            <button onClick={saveSettings} className="px-5 py-2.5 rounded-lg bg-launcher-primary text-launcher-bg font-bold text-sm hover:bg-launcher-primary-dim transition-colors flex items-center gap-2">
              {saved ? <><Check className="w-4 h-4" /> Сохранено</> : 'Сохранить настройки'}
            </button>
          </div>

        </div>
      </div>
    </div>
  );
}