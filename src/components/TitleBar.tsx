import { Minus, Square, X } from 'lucide-react';

// Кастомная шапка окна: лаунчер работает с frame: false, поэтому кнопки
// свернуть/развернуть/закрыть и область перетаскивания — наша забота.
// В браузерном режиме (без electronAPI) шапка не рисуется.

type AppRegion = 'drag' | 'no-drag';

const region = (r: AppRegion) => ({ WebkitAppRegion: r }) as React.CSSProperties;

export function TitleBar() {
  const api = (window as unknown as { electronAPI?: { windowMinimize: () => Promise<void>; windowMaximize: () => Promise<void>; windowClose: () => Promise<void> } }).electronAPI;
  if (!api?.windowClose) return null;

  return (
    <div
      // z-[95]: выше оверлея режима редактирования (z-[90]) и модалок (z-50), чтобы
      // кнопки окна и перетаскивание работали всегда.
      className="h-9 shrink-0 flex items-center justify-between pl-4 pr-0 select-none bg-launcher-bg border-b border-launcher-border z-[95]"
      style={region('drag')}
      onDoubleClick={() => void api.windowMaximize()}
    >
      <div className="flex items-center gap-2 font-display text-sm font-semibold tracking-wide">
        <span className="text-launcher-primary">VerteX</span>
        <span className="text-launcher-text">Launcher</span>
      </div>

      <div className="flex h-full" style={region('no-drag')} onDoubleClick={(e) => e.stopPropagation()}>
        <button
          onClick={() => void api.windowMinimize()}
          className="h-full w-12 flex items-center justify-center text-launcher-muted hover:bg-white/10 hover:text-launcher-text transition-colors"
          aria-label="Свернуть"
        >
          <Minus className="w-4 h-4" />
        </button>
        <button
          onClick={() => void api.windowMaximize()}
          className="h-full w-12 flex items-center justify-center text-launcher-muted hover:bg-white/10 hover:text-launcher-text transition-colors"
          aria-label="Развернуть"
        >
          <Square className="w-3.5 h-3.5" />
        </button>
        <button
          onClick={() => void api.windowClose()}
          className="h-full w-12 flex items-center justify-center text-launcher-muted hover:bg-launcher-danger hover:text-white transition-colors"
          aria-label="Закрыть"
        >
          <X className="w-4 h-4" />
        </button>
      </div>
    </div>
  );
}
