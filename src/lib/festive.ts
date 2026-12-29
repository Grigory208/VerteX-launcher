// 🎄 Новогодняя тема: снегопад + гирлянда. Включается автоматически в сезон
// (15 декабря — 14 января), переключается в Настройках → «Оформление».
// Настройка живёт в localStorage — это чисто визуальная фича рендерера.

const KEY = 'vertex-festive-theme'; // 'on' | 'off' — если null, решает сезон

export function isFestiveSeason(now: Date = new Date()): boolean {
  const m = now.getMonth(); // 0-based: 11 = декабрь, 0 = январь
  const d = now.getDate();
  return (m === 11 && d >= 15) || (m === 0 && d <= 14);
}

export function readFestivePref(): boolean {
  try {
    const raw = localStorage.getItem(KEY);
    if (raw === 'on') return true;
    if (raw === 'off') return false;
  } catch { /* localStorage может быть недоступен */ }
  return isFestiveSeason();
}

export function writeFestivePref(enabled: boolean): void {
  try {
    // Записываем только если пользователь chose иначе, чем сезон решил бы сам —
    // тогда после сезона настройка «рассосётся» автоматически.
    if (enabled === isFestiveSeason()) localStorage.removeItem(KEY);
    else localStorage.setItem(KEY, enabled ? 'on' : 'off');
  } catch { /* ignore */ }
  window.dispatchEvent(new CustomEvent('vertex-festive-change', { detail: enabled }));
}
