package ru.vertex.jarvis;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.FloatControl;
import javax.sound.sampled.SourceDataLine;

/**
 * JarvisSiren 0.12.7 — сирена на чистой Java (javax.sound.sampled), БЕЗ Minecraft-API.
 *
 * Включается, когда в области игрока (по официальной карте тревог ubilling.net.ua)
 * объявляется воздушная тревога — так же, как реальные уличные сирены.
 *
 * ЧЕСТНО: сервис detector-aero.ru (карта БПЛА) запрошен сэром, но он ЯВНО запрещает
 * автоматический сбор данных — все API-эндпоинты отвечают 403 с сообщением
 * «Автоматический сбор данных с этого сервиса не разрешён — см. detector-aero.ru/terms»
 * и защищены браузерным proof-of-work. Обходить чужую защиту нельзя, поэтому
 * триггер сирены — объявление тревоги в своей области (тот же сигнал, что и у
 * настоящих сирен), а не траектории дронов.
 *
 * Звук генерируется математикой (синус с частотным свипом 400→800 Гц — классический
 * «вой» европейской сирены), 4 цикла по 2 с = ~8 секунд. Daemon-поток: игра не ждёт.
 * Если аудиоустройство недоступно — молча пишем в лог, ничего не падает.
 *
 * Версия-иммунно полностью: никаких классов Minecraft.
 */
final class JarvisSiren {
    private JarvisSiren() {
    }

    private static final int RATE = 22050;     // Гц
    private static final int WAIL_MS = 2000;   // один цикл воя
    private static final int CYCLES = 4;       // всего ~8 секунд
    private static final double AMP = 0.30;    // умеренная громкость

    private static volatile boolean playing;

    /** Запустить сирену (если включена в настройках). Не блокирует вызывающий поток. */
    static void play() {
        if (JarvisMod.CONFIG.aiSiren != Boolean.TRUE) return;
        if (playing) return; // уже воет
        playing = true;
        Thread t = new Thread(JarvisSiren::run, "vertexjarvis-siren");
        t.setDaemon(true);
        t.start();
    }

    private static void run() {
        try {
            AudioFormat fmt = new AudioFormat(RATE, 16, 1, true, false);
            byte[] pcm = generate();
            try (SourceDataLine line = AudioSystem.getSourceDataLine(fmt)) {
                line.open(fmt, RATE); // буфер на 1 с
                // громкость системного микшера — мягко, если можно
                try {
                    FloatControl g = (FloatControl) line.getControl(FloatControl.Type.MASTER_GAIN);
                    g.setValue(-6.0f);
                } catch (Throwable ignored) {
                }
                line.start();
                for (int off = 0; off < pcm.length; off += RATE) {
                    if (!playing) break;
                    int len = Math.min(RATE, pcm.length - off);
                    line.write(pcm, off, len);
                }
                line.drain();
            }
        } catch (Throwable t) {
            JarvisMod.LOGGER.warn("[vertexjarvis] сирена не сыграла: {}", t.toString());
        } finally {
            playing = false;
        }
    }

    /** PCM 16-bit mono: 4 воя 400→800→400 Гц с плавными краями (без щелчков). */
    static byte[] generate() {
        int total = WAIL_MS * CYCLES;
        byte[] out = new byte[total * RATE / 1000 * 2];
        int i = 0;
        double phase = 0.0;
        for (int ms = 0; ms < total; ms++) {
            // позиция внутри цикла воя 0..1
            double t = (ms % WAIL_MS) / (double) WAIL_MS;
            // частота: свип 400→800→400 (по sin — плавный разворот на краях)
            double f = 600.0 + 200.0 * Math.sin(2 * Math.PI * t);
            double env = fade(ms, total, 300); // плавные первые/последние 300 мс
            for (int s = 0; s < RATE / 1000; s++) {
                phase += 2 * Math.PI * f / RATE;
                double v = Math.sin(phase) * AMP * env;
                short sample = (short) Math.max(-32768, Math.min(32767, v * 32767));
                out[i++] = (byte) (sample & 0xFF);
                out[i++] = (byte) ((sample >> 8) & 0xFF);
            }
        }
        return out;
    }

    private static double fade(int ms, int total, int edge) {
        double e = 1.0;
        if (ms < edge) e = ms / (double) edge;
        if (total - ms < edge) e = Math.min(e, (total - ms) / (double) edge);
        return e;
    }
}
