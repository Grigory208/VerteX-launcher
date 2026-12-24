import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import App from './App.tsx';
import './index.css';

// ═══════════ Страховка самого верхнего уровня: показываем ЛЮБУЮ ошибку на экране ═══════════
// Если падает даже монтирование React (вне ErrorBoundary), окно раньше становилось пустым
// без объяснений. Теперь текст ошибки появится прямо в углу окна — скопируй и пришли.
function showFatal(title: string, detail: string) {
  try {
    let box = document.getElementById('vertex-fatal-error');
    if (!box) {
      box = document.createElement('div');
      box.id = 'vertex-fatal-error';
      box.style.cssText = 'position:fixed;left:12px;right:12px;bottom:12px;z-index:99999;background:#1a1020;border:1px solid #e5484d;border-radius:12px;padding:14px;color:#ffb4b6;font:12px/1.5 monospace;max-height:45vh;overflow:auto;white-space:pre-wrap;word-break:break-word;';
      document.body.appendChild(box);
    }
    box.textContent += `${title}\n${detail}\n\n`;
  } catch { /* нет DOM — значит, ошибка до загрузки HTML */ }
}

window.addEventListener('error', (e) => {
  showFatal('Ошибка страницы:', `${e.message}\n${e.filename}:${e.lineno}:${e.colno}\n${e.error?.stack || ''}`);
});
window.addEventListener('unhandledrejection', (e) => {
  const r: any = e.reason;
  showFatal('Непойманное обещание упало:', `${r?.stack || r?.message || String(r)}`);
});

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <App />
  </StrictMode>
);
