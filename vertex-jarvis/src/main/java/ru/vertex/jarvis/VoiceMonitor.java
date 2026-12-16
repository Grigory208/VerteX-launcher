package ru.vertex.jarvis;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.TargetDataLine;

/**
 * Слушает микрофон игрока и определяет, говорит ли он СЕЙЧАС (громкость RMS).
 * Чистая javax.sound.sampled — ни одной ссылки на Minecraft, версий-иммунно.
 *
 * Зачем: Джарвис «реагирует на голос» — реактор ярче, катушки быстрее, ядро пульсирует,
 * при начале речи он может коротко отвечать «Слушаю вас, сэр».
 *
 * Бережно к слабому ПК: 8 кГц моно 16-бит, буфер 1024 байта, чтение раз в ~64 мс,
 * поток-daemon (не держит игру при выходе). Если микрофона нет или доступ запрещён —
 * мод молча продолжает работать без голосовых реакций (failed=true, одна строка в лог).
 */
public final class VoiceMonitor {
    private VoiceMonitor() {}

    private static volatile boolean speaking = false; // игрок говорит прямо сейчас
    private static volatile boolean running = false;
    private static volatile boolean failed = false;
    /** Уровень 0..1 (сглаженный RMS) — для плавной подсветки реактора. */
    private static volatile double level = 0;

    private static final double THRESHOLD = 0.035; // порог «говорит» (нормализованный RMS)

    public static void start() {
        if (running || failed) return;
        try {
            AudioFormat fmt = new AudioFormat(8000f, 16, 1, true, false);
            DataLine.Info info = new DataLine.Info(TargetDataLine.class, fmt);
            if (!AudioSystem.isLineSupported(info)) {
                failed = true;
                System.out.println("[vertexjarvis] микрофон недоступен — голосовые реакции отключены");
                return;
            }
            TargetDataLine line = (TargetDataLine) AudioSystem.getLine(info);
            line.open(fmt, 2048);
            line.start();
            running = true;
            Thread th = new Thread(() -> {
                byte[] buf = new byte[1024];
                while (running) {
                    try {
                        int n = line.read(buf, 0, buf.length);
                        if (n > 2) {
                            long sum = 0;
                            int cnt = 0;
                            for (int i = 0; i + 1 < n; i += 2) {
                                int s = (short) ((buf[i] & 0xFF) | (buf[i + 1] << 8));
                                sum += (long) s * s;
                                cnt++;
                            }
                            double rms = cnt > 0 ? Math.sqrt(sum / (double) cnt) / 32768.0 : 0;
                            speaking = rms > THRESHOLD;
                            // сглаживание для плавного свечения (быстро вверх, медленно вниз)
                            level = rms > level ? Math.min(1, rms * 6) : level * 0.92;
                        }
                        Thread.sleep(16);
                    } catch (InterruptedException e) {
                        break;
                    } catch (Throwable e) {
                        failed = true;
                        break;
                    }
                }
                try { line.stop(); line.close(); } catch (Throwable ignored) {}
            }, "VertexJarvis-Voice");
            th.setDaemon(true);
            th.start();
        } catch (Throwable t) {
            failed = true;
            running = false;
            System.out.println("[vertexjarvis] микрофон недоступен (" + t.getClass().getSimpleName() + ") — голосовые реакции отключены");
        }
    }

    /** true — игрок говорит прямо сейчас (громко). */
    public static boolean isSpeaking() { return speaking && !failed; }

    /** Сглаженный уровень 0..1 — для яркости реактора. */
    public static double getLevel() { return failed ? 0 : level; }

    /** false — микрофона нет/не заработал: реакции на голос отключены. */
    public static boolean isAvailable() { return !failed && running; }
}
