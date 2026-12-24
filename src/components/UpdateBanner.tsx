import { useState, useEffect } from 'react';
import { Download, RefreshCw, RotateCcw, X } from 'lucide-react';

// ═══════════════════ БАННЕР АВТООБНОВЛЕНИЯ ═══════════════════
// Слушает события 'update-status' из main-процесса (electron-updater + GitHub Releases).
// Показывается только когда есть что показать: новая версия / прогресс / готовность.

type UpdateStatus = {
  state: 'checking' | 'available' | 'up-to-date' | 'downloading' | 'downloaded' | 'error' | 'dev' | 'unavailable';
  version?: string;
  percent?: number;
  message?: string;
};

export function UpdateBanner() {
  const [status, setStatus] = useState<UpdateStatus | null>(null);
  const [dismissed, setDismissed] = useState(false);

  useEffect(() => {
    const api = (window as any).electronAPI;
    const off = api?.onUpdateStatus?.((s: UpdateStatus) => {
      // up-to-date и dev-статусы — тихо прячем баннер, ошибки не спамим повторно
      if (s.state === 'up-to-date' || s.state === 'dev' || s.state === 'unavailable' || s.state === 'checking') {
        setStatus(null);
        return;
      }
      setStatus((prev) => (s.state === 'error' && prev?.state === 'error' && prev.message === s.message ? prev : s));
    });
    return () => off?.();
  }, []);

  if (!status || dismissed) return null;

  return (
    <div className="fixed bottom-4 right-4 z-50 max-w-sm bg-launcher-surface border border-launcher-primary/40 rounded-xl shadow-2xl p-4 space-y-2.5">
      {status.state === 'available' && (
        <>
          <div className="flex items-start justify-between gap-3">
            <p className="text-sm font-semibold flex items-center gap-2">
              <RefreshCw className="w-4 h-4 text-launcher-primary shrink-0" />
              Доступна версия {status.version || 'новее'}
            </p>
            <button onClick={() => setDismissed(true)} className="text-launcher-muted hover:text-launcher-text" aria-label="Скрыть">
              <X className="w-4 h-4" />
            </button>
          </div>
          <p className="text-xs text-launcher-muted">Обновление скачается в фоне и установится при перезапуске лаунчера.</p>
          <button
            onClick={() => (window as any).electronAPI?.updateDownload?.()}
            className="w-full flex items-center justify-center gap-2 px-4 py-2 rounded-lg bg-launcher-primary text-launcher-bg font-semibold text-xs hover:brightness-110"
          >
            <Download className="w-4 h-4" /> Скачать обновление
          </button>
        </>
      )}

      {status.state === 'downloading' && (
        <>
          <p className="text-sm font-semibold flex items-center gap-2">
            <Download className="w-4 h-4 text-launcher-primary shrink-0 animate-pulse" />
            Скачиваю обновление… {status.percent ?? 0}%
          </p>
          <div className="h-1.5 rounded-full bg-launcher-elevated overflow-hidden">
            <div className="h-full bg-launcher-primary transition-all" style={{ width: `${status.percent ?? 0}%` }} />
          </div>
        </>
      )}

      {status.state === 'downloaded' && (
        <>
          <p className="text-sm font-semibold flex items-center gap-2">
            <RefreshCw className="w-4 h-4 text-green-400 shrink-0" />
            Обновление {status.version} готово
          </p>
          <button
            onClick={() => (window as any).electronAPI?.updateInstall?.()}
            className="w-full flex items-center justify-center gap-2 px-4 py-2 rounded-lg bg-launcher-primary text-launcher-bg font-semibold text-xs hover:brightness-110"
          >
            <RotateCcw className="w-4 h-4" /> Перезапустить и установить
          </button>
        </>
      )}

      {status.state === 'error' && (
        <div className="flex items-start justify-between gap-3">
          <p className="text-xs text-launcher-muted">
            Проверка обновлений не удалась — играем на текущей версии. (
            <button onClick={() => (window as any).electronAPI?.updateCheck?.()} className="underline hover:text-launcher-text">повторить</button>)
          </p>
          <button onClick={() => setDismissed(true)} className="text-launcher-muted hover:text-launcher-text" aria-label="Скрыть">
            <X className="w-4 h-4" />
          </button>
        </div>
      )}
    </div>
  );
}
