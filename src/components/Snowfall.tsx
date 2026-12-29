import { useEffect, useRef } from 'react';

// Снегопад на canvas: лёгкий (один rAF-цикл, ~90 снежинок, без ре-рендеров React),
// pointer-events-none — клики проходят сквозь, поверх всего кроме модалок не мешает.
const FLAKE_COUNT = 90;

type Flake = {
  x: number; y: number;
  r: number;          // радиус, px
  speedY: number;     // падение, px/с
  drift: number;      // амплитуда покачивания, px
  driftPhase: number; // фаза синуса
  driftSpeed: number;
  opacity: number;
};

export function Snowfall() {
  const canvasRef = useRef<HTMLCanvasElement | null>(null);

  useEffect(() => {
    const canvas = canvasRef.current;
    if (!canvas) return;
    const ctx = canvas.getContext('2d');
    if (!ctx) return;

    let raf = 0;
    let width = 0;
    let height = 0;
    const dpr = Math.min(window.devicePixelRatio || 1, 2);

    const resize = () => {
      width = window.innerWidth;
      height = window.innerHeight;
      canvas.width = Math.floor(width * dpr);
      canvas.height = Math.floor(height * dpr);
      ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    };
    resize();

    const spawn = (anywhere: boolean): Flake => ({
      x: Math.random() * width,
      y: anywhere ? Math.random() * height : -10,
      r: 1 + Math.random() * 2.4,
      speedY: 28 + Math.random() * 55,
      drift: 8 + Math.random() * 22,
      driftPhase: Math.random() * Math.PI * 2,
      driftSpeed: 0.4 + Math.random() * 0.9,
      opacity: 0.35 + Math.random() * 0.5,
    });

    const flakes: Flake[] = Array.from({ length: FLAKE_COUNT }, () => spawn(true));

    let last = performance.now();
    const tick = (now: number) => {
      const dt = Math.min((now - last) / 1000, 0.05); // clamp:tab switch не копит прыжок
      last = now;
      ctx.clearRect(0, 0, width, height);
      ctx.fillStyle = '#ffffff';
      for (let i = 0; i < flakes.length; i++) {
        const f = flakes[i];
        f.y += f.speedY * dt;
        f.driftPhase += f.driftSpeed * dt;
        const x = f.x + Math.sin(f.driftPhase) * f.drift;
        if (f.y > height + 12) flakes[i] = spawn(false);
        ctx.globalAlpha = f.opacity;
        ctx.beginPath();
        ctx.arc(x, f.y, f.r, 0, Math.PI * 2);
        ctx.fill();
      }
      ctx.globalAlpha = 1;
      raf = requestAnimationFrame(tick);
    };
    raf = requestAnimationFrame(tick);

    window.addEventListener('resize', resize);
    return () => {
      cancelAnimationFrame(raf);
      window.removeEventListener('resize', resize);
    };
  }, []);

  return (
    <canvas
      ref={canvasRef}
      aria-hidden
      className="fixed inset-0 z-[60] pointer-events-none"
      // z-[60]: над контентом и модалками (z-50), под тайтлбаром (z-[95]).
      // Снежинки полупрозрачные и мелкие — читаемости не мешают.
    />
  );
}
