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
    public boolean toggleSneak = false; // залипание приседания (левый Shift)
    public boolean fullbright = false;  // максимальная яркость (гамма 16)
    public boolean critParticles = true; // кастомные частицы при ударе
    // ==== косметика ====
    public boolean pet = true;           // летающий предмет-питомец за курсором (как в Lunar)
    public boolean bedGlow = true;       // 1.0.11: подсветка блоков защиты кровати (Бедварс)

    /** Сохранённые позиции панелей: id -> [x, y] в GUI-координатах. Нет записи — авто-позиция. */
    public Map<String, int[]> positions = new LinkedHashMap<>();
    /** Масштаб панелей: id -> множитель (0.5–2.0). Нет записи — 1.0. */
    public Map<String, Double> scales = new LinkedHashMap<>();
    /** Цвет акцента: имя пресета (accentName). */
    public String accent = "green";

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
            case "toggleSneak":  return toggleSneak;
            case "fullbright":   return fullbright;
            case "critParticles": return critParticles;
            case "pet":          return pet;
            default:            return false;
        }
    }

    /** множитель масштаба панели (1.0 по умолчанию). */
    public double scale(String id) {
        Double s = scales.get(id);
        return s == null ? 1.0 : s;
    }

    public void setScale(String id, double s) {
        s = Math.max(0.5, Math.min(2.0, Math.round(s * 10.0) / 10.0));
        if (Math.abs(s - 1.0) < 0.05) scales.remove(id); else scales.put(id, s);
    }

    public void resetWidget(String id) {
        positions.remove(id);
        scales.remove(id);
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
            case "toggleSneak" -> toggleSneak = v;
            case "fullbright" -> fullbright = v;
            case "critParticles" -> critParticles = v;
            case "pet" -> pet = v;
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
                    if (parsed.scales != null) {
                        this.scales = parsed.scales;
                    }
                    if (parsed.accent != null) {
                        this.accent = parsed.accent;
                    }
                    // 1.0.11: bedGlow — отдельное поле (не входит в IDS-тумблеры панелей)
                    this.bedGlow = parsed.bedGlow;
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
            "coords", "effects", "toggleSprint", "toggleSneak", "fullbright", "critParticles",
            "pet"
    };

    /** панели, у которых есть виджет на экране (для вкладки «Вид»). */
    public static final String[] VIEW_IDS = {
            "keystrokes", "fps", "ping", "server", "memory", "clock", "direction",
            "speed", "reach", "combo", "tnt", "waila", "armor", "saturation",
            "coords", "effects"
    };

    /** пресеты акцентного цвета: имя -> ARGB. */
    public static final String[] ACCENT_NAMES = {"green", "cyan", "orange", "purple", "red", "white"};
    public static final int[] ACCENT_COLORS = {
            0xFF00E676, 0xFF00D4FF, 0xFFFF9F43, 0xFFB388FF, 0xFFFF5470, 0xFFE2E8F0
    };

    public static int accentColor(String name) {
        for (int i = 0; i < ACCENT_NAMES.length; i++) {
            if (ACCENT_NAMES[i].equals(name)) return ACCENT_COLORS[i];
        }
        return ACCENT_COLORS[0];
    }
}
