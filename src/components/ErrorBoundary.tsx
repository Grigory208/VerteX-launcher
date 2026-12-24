import { Component, type ReactNode } from 'react';

// ═══════════════════ ErrorBoundary — страховка от «белого экрана» ═══════════════════
// Если вкладка падает при рендере — раньше умирало всё приложение (пустой экран).
// Теперь падает только вкладка, а вместо неё виден текст ошибки и кнопки действий.

interface Props { children: ReactNode; }
interface State { error: Error | null; }

export class ErrorBoundary extends Component<Props, State> {
  state: State = { error: null };

  static getDerivedStateFromError(error: Error): State {
    return { error };
  }

  componentDidCatch(error: Error, info: unknown) {
    console.error('[ErrorBoundary] падение вкладки:', error, info);
  }

  render() {
    if (this.state.error) {
      const text = `${this.state.error.message}\n\n${(this.state.error.stack || '').slice(0, 1500)}`;
      return (
        <div className="h-full overflow-y-auto p-6 md:p-10">
          <div className="max-w-2xl mx-auto bg-launcher-surface border border-launcher-danger/40 rounded-xl p-6 space-y-4">
            <h2 className="text-lg font-bold text-launcher-danger">Вкладка упала с ошибкой</h2>
            <p className="text-sm text-launcher-muted">
              Остальное приложение работает. Ниже — текст ошибки: отправь его разработчику (или Джарвису),
              это поможет починить быстро.
            </p>
            <pre className="bg-black/60 border border-launcher-border rounded-lg p-3 text-[11px] font-mono text-launcher-danger/90 whitespace-pre-wrap break-all max-h-64 overflow-y-auto">
              {text}
            </pre>
            <div className="flex flex-wrap gap-2">
              <button
                onClick={() => navigator.clipboard?.writeText(text)}
                className="px-4 py-2 rounded-lg bg-launcher-primary text-launcher-bg text-sm font-semibold hover:brightness-110"
              >
                Скопировать ошибку
              </button>
              <button
                onClick={() => this.setState({ error: null })}
                className="px-4 py-2 rounded-lg border border-launcher-border text-sm hover:border-launcher-primary/50"
              >
                Попробовать снова
              </button>
            </div>
          </div>
        </div>
      );
    }
    return this.props.children;
  }
}
