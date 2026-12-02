package ru.vertex.jarvis;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Конфиг Джарвиса: <gameDir>/vertex-jarvis.json.
 */
public final class JarvisConfig {
    public boolean enabled = true;  // мод Джарвиса активен
    public boolean voice = true;    // озвучка реплик (ванильный диктор)
    public boolean showOrb = true;  // шар виден (Ctrl+J переключает)

    private transient Path path;

    public void load() {
        try {
            path = FabricLoader.getInstance().getGameDir().resolve("vertex-jarvis.json");
            if (Files.exists(path)) {
                Gson g = new Gson();
                JarvisConfig parsed = g.fromJson(Files.readString(path, StandardCharsets.UTF_8), JarvisConfig.class);
                if (parsed != null) {
                    this.enabled = parsed.enabled;
                    this.voice = parsed.voice;
                    this.showOrb = parsed.showOrb;
                }
            }
        } catch (Throwable t) {
            JarvisMod.LOGGER.warn("[vertexjarvis] конфиг не прочитан: {}", t.toString());
        }
    }

    public void save() {
        try {
            if (path == null) return;
            Gson g = new GsonBuilder().setPrettyPrinting().create();
            Files.writeString(path, g.toJson(this), StandardCharsets.UTF_8);
        } catch (Throwable t) {
            JarvisMod.LOGGER.warn("[vertexjarvis] конфиг не сохранён: {}", t.toString());
        }
    }
}
