import { useState, useEffect, useCallback } from 'react';
import {
  Gauge, RefreshCw, Zap, CheckCircle2, AlertTriangle, XCircle,
  PackageOpen, Undo2, ChevronDown, ChevronUp, HardDrive, ShieldAlert,
} from 'lucide-react';

// ═══════════════════ МОД-ОПТИМИЗАТОР (фаза 18) ═══════════════════
// Скан папки mods/ → отчёт (что есть, чего не хватает, дубли) →
// установка недостающих оптимизаторов в один клик → откат.

interface ScanData {
  success: boolean;
  modsDir?: string;
  files?: string[];
  found?: { slug: string; name: string; category: string; file: string }[];
  missing?: { modrinth_id: string; slug: string; name: string; why: string }[];
  duplicates?: { slug: string; name: string; files: string[] }[];
  unknownCount?: number;
  backup?: { slug: string; name: string; file: string }[];
  error?: string;
}

const MC_VERSIONS = ['1.21.11', '1.21.8', '1.21.5', '1.21.4', '1.21.1', '1.21', '1.20.6', '1.20.4', '1.20.1', '1.19.4', '1.19.2', '1.18.2', '1.16.5'];
const LOADERS = [
  { value: 'fabric', label: 'Fabric' },
  { value: 'forge', label: 'Forge' },
  { value: 'quilt', label: 'Quilt' },
  { value: 'neoforge', label: 'NeoForge' },
];

export function OptimizerView() {
  const [scanning, setScanning] = useState(false);
  const [applying, setApplying] = useState(false);
  const [restoring, setRestoring] = useState(false);
  const [scan, setScan] = useState<ScanData | null>(null);
  const [mcVersion, setMcVersion] = useState('1.21.11');
  const [loader, setLoader] = useState('fabric');
  const [result, setResult] = useState<{ installed: number; failed: { slug: string; error: string }[] } | null>(null);
  const [restored, setRestored] = useState<number | null>(null);
  const [showWhy, setShowWhy] = useState<Record<string, boolean>>({});

  const doScan = useCallback(async () => {
    setScanning(true);
    setResult(null);
    setRestored(null);
    try {
      const api = (window as any).electronAPI;
      const settings = await api?.getLauncherSettings?.();
      const data: ScanData = await api?.optimizerScan?.({ gamePath: settings?.gamePath || '' });
      setScan(data || { success: false, error: 'нет ответа' });
    } catch (e: any) {
      setScan({ success: false, error: e?.message || String(e) });
    }
    setScanning(false);
  }, []);

  useEffect(() => { doScan(); }, [doScan]);

  const doApply = async () => {
    setApplying(true);
    setResult(null);
    try {
      const api = (window as any).electronAPI;
      const settings = await api?.getLauncherSettings?.();
      const r = await api?.optimizerApply?.({ gamePath: settings?.gamePath || '', mcVersion, loader, slugs: null });
      setResult({ installed: r?.installed?.length ?? 0, failed: r?.failed ?? [] });
      await doScan();
    } catch (e: any) {
      setResult({ installed: 0, failed: [{ slug: '—', error: e?.message || String(e) }] });
    }
    setApplying(false);
  };

  const doRestore = async () => {
    if (!scan?.backup?.length) return;
    if (!confirm(`Удалить ${scan.backup.length} мод(ов), установленных оптимизатором?`)) return;
    setRestoring(true);
    try {
      const api = (window as any).electronAPI;
      const settings = await api?.getLauncherSettings?.();
      const r = await api?.optimizerRestore?.({ gamePath: settings?.gamePath || '' });
      setRestored(r?.removed?.length ?? 0);
      await doScan();
    } catch (_) {}
    setRestoring(false);
  };

  const perfFound = (scan?.found || []).filter((f) => f.category === 'performance');
  const missingCount = scan?.missing?.length ?? 0;
  const perfScore = Math.min(100, Math.round((perfFound.length / (perfFound.length + missingCount || 1)) * 100));

  return (
    <div className="h-full overflow-y-auto p-6 md:p-10">
      <div className="max-w-3xl mx-auto space-y-6">
        <header className="flex items-start gap-4">
          <div className="w-12 h-12 rounded-xl bg-launcher-primary/15 border border-launcher-primary/30 flex items-center justify-center shrink-0">
            <Gauge className="w-6 h-6 text-launcher-primary" />
          </div>
          <div>
            <h1 className="text-2xl font-bold font-display">Мод-Оптимизатор</h1>
            <p className="text-launcher-muted text-sm mt-1">
              Проверяет папку mods: есть ли моды, которые ускоряют FPS, и нет ли мусора.
              Работает локально, ничего не удаляет без вашего ведома.
            </p>
          </div>
        </header>

        {/* Выбор версии/загрузчика */}
        <section className="bg-launcher-surface border border-launcher-border rounded-xl p-5 flex flex-wrap items-end gap-4">
          <div>
            <label className="block text-xs text-launcher-muted mb-1.5">Версия Minecraft</label>
            <select value={mcVersion} onChange={(e) => setMcVersion(e.target.value)} className="bg-launcher-elevated border border-launcher-border rounded-lg px-3 py-2 text-sm">
              {MC_VERSIONS.map((v) => <option key={v} value={v}>{v}</option>)}
            </select>
          </div>
          <div>
            <label className="block text-xs text-launcher-muted mb-1.5">Загрузчик</label>
            <select value={loader} onChange={(e) => setLoader(e.target.value)} className="bg-launcher-elevated border border-launcher-border rounded-lg px-3 py-2 text-sm">
              {LOADERS.map((l) => <option key={l.value} value={l.value}>{l.label}</option>)}
            </select>
          </div>
          <button
            onClick={doScan}
            disabled={scanning}
            className="ml-auto flex items-center gap-2 px-4 py-2.5 rounded-lg bg-launcher-elevated border border-launcher-border hover:border-launcher-primary/50 text-sm disabled:opacity-50"
          >
            <RefreshCw className={`w-4 h-4 ${scanning ? 'animate-spin' : ''}`} /> Пересканировать
          </button>
        </section>

        {scan && !scan.success && (
          <div className="bg-launcher-danger/10 border border-launcher-danger/30 rounded-xl p-5 text-launcher-danger text-sm flex items-center gap-3">
            <XCircle className="w-5 h-5 shrink-0" /> Ошибка скана: {scan.error}
          </div>
        )}

        {scan?.success && (
          <>
            {/* Оценка */}
            <section className="bg-launcher-surface border border-launcher-border rounded-xl p-5">
              <div className="flex items-center justify-between mb-2">
                <span className="text-sm font-medium">Оптимизационный балл</span>
                <span className="text-2xl font-bold text-launcher-primary">{perfScore}%</span>
              </div>
              <div className="h-2.5 rounded-full bg-launcher-elevated overflow-hidden">
                <div className="h-full bg-gradient-to-r from-launcher-primary-dim to-launcher-primary rounded-full transition-all duration-700" style={{ width: `${perfScore}%` }} />
              </div>
              <p className="text-xs text-launcher-muted mt-2">
                {scan.files?.length ?? 0} jar в mods · найдено оптимизаторов: {perfFound.length} · не хватает: {missingCount}
                {scan.unknownCount ? ` · прочих модов: ${scan.unknownCount}` : ''}
              </p>
            </section>

            {/* Что найдено */}
            {scan.found && scan.found.length > 0 && (
              <section className="bg-launcher-surface border border-launcher-border rounded-xl p-5">
                <h2 className="text-sm font-semibold mb-3 flex items-center gap-2"><CheckCircle2 className="w-4 h-4 text-green-400" /> Уже установлены</h2>
                <div className="flex flex-wrap gap-2">
                  {scan.found.map((f) => (
                    <span key={f.slug} className="text-xs px-3 py-1.5 rounded-full bg-green-500/10 border border-green-500/20 text-green-300">{f.name}</span>
                  ))}
                </div>
              </section>
            )}

            {/* Чего не хватает */}
            {scan.missing && scan.missing.length > 0 && (
              <section className="bg-launcher-surface border border-launcher-border rounded-xl p-5">
                <h2 className="text-sm font-semibold mb-3 flex items-center gap-2"><Zap className="w-4 h-4 text-launcher-primary" /> Рекомендуем добавить</h2>
                <div className="space-y-2">
                  {scan.missing.map((m) => (
                    <div key={m.slug} className="border border-launcher-border rounded-lg p-3 bg-launcher-elevated/40">
                      <button onClick={() => setShowWhy((s) => ({ ...s, [m.slug]: !s[m.slug] }))} className="flex items-center gap-2 text-left w-full">
                        <span className="text-sm font-medium">{m.name}</span>
                        {showWhy[m.slug] ? <ChevronUp className="w-3.5 h-3.5 text-launcher-muted" /> : <ChevronDown className="w-3.5 h-3.5 text-launcher-muted" />}
                      </button>
                      {showWhy[m.slug] && <p className="text-xs text-launcher-muted mt-1.5">{m.why}</p>}
                    </div>
                  ))}
                </div>
                <button
                  onClick={doApply}
                  disabled={applying}
                  className="mt-4 w-full flex items-center justify-center gap-2 px-4 py-3 rounded-lg bg-launcher-primary text-launcher-bg font-semibold text-sm hover:brightness-110 disabled:opacity-50 transition"
                >
                  {applying ? <><RefreshCw className="w-4 h-4 animate-spin" /> Устанавливаю…</> : <><Zap className="w-4 h-4" /> Установить всё ({scan.missing.length})</>}
                </button>
                <p className="text-[11px] text-launcher-muted mt-2 text-center">
                  Скачается с Modrinth под {mcVersion} / {LOADERS.find((l) => l.value === loader)?.label}. Откат — кнопкой ниже.
                </p>
              </section>
            )}

            {/* Дубли */}
            {scan.duplicates && scan.duplicates.length > 0 && (
              <section className="bg-launcher-surface border border-amber-500/30 rounded-xl p-5">
                <h2 className="text-sm font-semibold mb-3 flex items-center gap-2 text-amber-400"><ShieldAlert className="w-4 h-4" /> Возможные дубликаты</h2>
                <div className="space-y-2">
                  {scan.duplicates.map((d, i) => (
                    <div key={`${d.slug}-${i}`} className="border border-amber-500/20 rounded-lg p-3 bg-amber-500/5">
                      <p className="text-sm font-medium text-amber-300">{d.name}</p>
                      <div className="mt-1 space-y-0.5">
                        {d.files.map((f) => <p key={f} className="text-xs text-launcher-muted font-mono break-all">{f}</p>)}
                      </div>
                    </div>
                  ))}
                </div>
                <p className="text-[11px] text-launcher-muted mt-2">Два jar одного мода → краш. Оставьте свежий (с большей версией), старый удалите вручную.</p>
              </section>
            )}

            {scan.files?.length === 0 && (
              <section className="bg-launcher-surface border border-launcher-border rounded-xl p-8 text-center">
                <PackageOpen className="w-10 h-10 text-launcher-muted mx-auto mb-3" />
                <p className="text-sm text-launcher-muted">Папка mods пуста — модов ещё нет. Установите рекомендованные выше, игра станет заметно быстрее.</p>
              </section>
            )}

            {/* Откат */}
            <section className="bg-launcher-surface border border-launcher-border rounded-xl p-5">
              <h2 className="text-sm font-semibold mb-2 flex items-center gap-2"><Undo2 className="w-4 h-4" /> Откат</h2>
              {scan.backup && scan.backup.length > 0 ? (
                <>
                  <p className="text-xs text-launcher-muted mb-3">Оптимизатор установил {scan.backup.length} мод(ов): {scan.backup.map((b) => b.name).join(', ')}</p>
                  <button onClick={doRestore} disabled={restoring} className="px-4 py-2 rounded-lg border border-launcher-danger/40 text-launcher-danger text-sm hover:bg-launcher-danger/10 disabled:opacity-50">
                    {restoring ? 'Удаляю…' : 'Удалить всё, что ставил оптимизатор'}
                  </button>
                </>
              ) : (
                <p className="text-xs text-launcher-muted">Пока ничего — после первой установки появится кнопка полного отката.</p>
              )}
              {restored !== null && <p className="text-xs text-green-400 mt-2">Удалено модов: {restored}.</p>}
            </section>

            {/* Результат применения */}
            {result && (
              <section className={`border rounded-xl p-5 ${result.failed.length === 0 ? 'border-green-500/30 bg-green-500/5' : 'border-amber-500/30 bg-amber-500/5'}`}>
                <h2 className="text-sm font-semibold flex items-center gap-2">
                  {result.failed.length === 0 ? <><CheckCircle2 className="w-4 h-4 text-green-400" /> Готово!</> : <><AlertTriangle className="w-4 h-4 text-amber-400" /> Частично</>}
                </h2>
                <p className="text-xs text-launcher-muted mt-1">Установлено модов: {result.installed}.</p>
                {result.failed.map((f) => (
                  <p key={f.slug} className="text-xs text-amber-300 mt-1.5">• {f.slug}: {f.error}</p>
                ))}
              </section>
            )}

            <p className="text-[11px] text-launcher-muted flex items-center gap-2 justify-center pb-4">
              <HardDrive className="w-3.5 h-3.5" /> Папка: {scan.modsDir}
            </p>
          </>
        )}
      </div>
    </div>
  );
}
