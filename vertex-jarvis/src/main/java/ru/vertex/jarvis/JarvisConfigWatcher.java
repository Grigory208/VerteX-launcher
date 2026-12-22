package ru.vertex.jarvis;

import net.fabricmc.loader.api.FabricLoader;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 0.12.6 — вотчер vertex-jarvis.json: настройки из меню VertexCore (вкладка «Джарвис»)
 * подхватываются на лету, без перезапуска игры. Daemon-поток, проверка mtime раз в 5 с —
 * ноль нагрузки. Моды не связаны классами: VertexCore пишет JSON, мы его читаем.
 *
 * Никакого Minecraft-API — версия-иммунно полностью.
 */
final class JarvisConfigWatcher {
    private JarvisConfigWatcher() {
    }

    static void start() {
        Thread t = new Thread(JarvisConfigWatcher::loop, "vertexjarvis-cfgwatch");
        t.setDaemon(true);
        t.start();
    }

    private static void loop() {
        long last = mtime();
        while (true) {
            try {
                Thread.sleep(5000);
            } catch (InterruptedException ignored) {
                return;
            }
            long now = mtime();
            if (now == last) continue;
            last = now;
            try {
                JarvisMod.CONFIG.load();
                JarvisAlerts.restartIfNeeded();
                JarvisMod.LOGGER.info("[vertexjarvis] настройки обновлены на лету (vertex-jarvis.json).");
            } catch (Throwable t) {
                JarvisMod.LOGGER.warn("[vertexjarvis] не смог применить новые настройки: {}", t.toString());
            }
        }
    }

    private static long mtime() {
        try {
            Path p = FabricLoader.getInstance().getGameDir().resolve("vertex-jarvis.json");
            return Files.exists(p) ? Files.getLastModifiedTime(p).toMillis() : 0L;
        } catch (Throwable t) {
            return 0L;
        }
    }
}
