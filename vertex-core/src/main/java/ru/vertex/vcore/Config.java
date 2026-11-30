package ru.vertex.vcore;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Тумблеры HUD-модулей + сохранённые позиции панелей.
 * Хранится в <gameDir>/vertex-core.json. Никаких зависимостей от нестабильных классов MC.
 */
public final class Config {
    // ==== текстовые HUD (по умолчанию — правый верхний угол) ====
    public boolean fps = true;         // FPS
    public boolean ping = true;        // пинг до сервера
    public boolean server = true;      // IP сервера
    public boolean memory = true;      // ОЗУ
    public boolean clock = true;       // реальное время
    public boolean direction = true;   // компас (сторона света)
    public boolean speed = true;       // скорость (м/с)
    public boolean reach = true;       // дистанция до цели
    public boolean combo = true;       // комбо-счётчик ударов
    public boolean tnt = true;         // таймер TNT
    public boolean saturation = true;  // насыщение
    public boolean coords = true;      // координаты XYZ
    public boolean effects = true;     // эффекты зелий
    // ==== отдельные панели ====
    public boolean keystrokes = true;  // WASD + ЛКМ/ПКМ (CPS)
    public boolean waila = true;       // что перед игроком (блок/моб)
    public boolean armor = true;       // броня + предметы в руках
    // ==== поведение ====
    public boolean toggleSprint = true; // всегда бег

    /** Сохранённые позиции панелей: id -> [x, y] в GUI-координатах. Нет записи — авто-позиция. */
    public Map<String, int[]> positions = new LinkedHashMap<>();

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private static Path file() {
        return FabricLoader.getInstance().getGameDir().resolve("vertex-core.json");
    }

    public boolean get(String id) {
        switch (id) {
            case "keystrokes":  return keystrokes;
            case "fps":         return fps;
            case "ping":        return ping;
            case "server":      return server;
            case "memory":      return memory;
            case "clock":       return clock;
            case "direction":   return direction;
            case "speed":       return speed;
            case "reach":       return reach;
            case "combo":       return combo;
            case "tnt":         return tnt;
            case "waila":       return waila;
            case "armor":       return armor;
            case "saturation":  return saturation;
            case "coords":      return coords;
            case "effects":     return effects;
            case "toggleSprint": return toggleSprint;
            default:            return false;
        }
    }

    public void set(String id, boolean v) {
        switch (id) {
            case "keystrokes" -> keystrokes = v;
            case "fps" -> fps = v;
            case "ping" -> ping = v;
            case "server" -> server = v;
            case "memory" -> memory = v;
            case "clock" -> clock = v;
            case "direction" -> direction = v;
            case "speed" -> speed = v;
            case "reach" -> reach = v;
            case "combo" -> combo = v;
            case "tnt" -> tnt = v;
            case "waila" -> waila = v;
            case "armor" -> armor = v;
            case "saturation" -> saturation = v;
            case "coords" -> coords = v;
            case "effects" -> effects = v;
            case "toggleSprint" -> toggleSprint = v;
        }
    }

    public void load() {
        try {
            Path f = file();
            if (Files.exists(f)) {
                String json = Files.readString(f, StandardCharsets.UTF_8);
                Config parsed = GSON.fromJson(json, Config.class);
                if (parsed != null) {
                    for (String id : IDS) {
                        set(id, parsed.get(id));
                    }
                    if (parsed.positions != null) {
                        this.positions = parsed.positions;
                    }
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

    public static final String[] IDS = {
            "keystrokes", "fps", "ping", "server", "memory", "clock", "direction",
            "speed", "reach", "combo", "tnt", "waila", "armor", "saturation",
            "coords", "effects", "toggleSprint"
    };
}
