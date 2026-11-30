package ru.vertex.vcore;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Тумблеры лунар-фич + сохранение в <gameDir>/vertex-core.json.
 * Никаких прямых зависимостей от нестабильных классов MC — чистые поля.
 */
public final class Config {
    // HUD-оверлеи
    public boolean keystrokes = true;   // WASD + клики (CPS)
    public boolean fps = true;          // FPS
    public boolean coords = true;       // координаты XYZ
    public boolean effects = true;      // активные эффекты зелий
    public boolean toggleSprint = true; // всегда бег

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private static Path file() {
        return FabricLoader.getInstance().getGameDir().resolve("vertex-core.json");
    }

    public void load() {
        try {
            Path f = file();
            if (Files.exists(f)) {
                String json = Files.readString(f, StandardCharsets.UTF_8);
                Config parsed = GSON.fromJson(json, Config.class);
                if (parsed != null) {
                    this.keystrokes = parsed.keystrokes;
                    this.fps = parsed.fps;
                    this.coords = parsed.coords;
                    this.effects = parsed.effects;
                    this.toggleSprint = parsed.toggleSprint;
                }
            }
        } catch (Throwable t) {
            VertexCore.LOGGER.warn("[vcore] конфиг не прочитан (использую дефолты): {}", t.toString());
        }
    }

    public void save() {
        try {
            Files.createDirectories(file().getParent());
            Files.writeString(file(), GSON.toJson(this), StandardCharsets.UTF_8);
        } catch (Throwable t) {
            VertexCore.LOGGER.warn("[vcore] конфиг не сохранён: {}", t.toString());
        }
    }
}
