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

    // ===== ИИ-мозг 0.6.0 (локальный Ollama; если не запущен — правила think 0.5.0) =====
    public Boolean aiEnabled = Boolean.TRUE;          // пробовать LLM (Boolean, чтобы старые конфиги не отключали ИИ)
    public String aiModel = "qwen2.5:0.5b";           // модель: ollama pull qwen2.5:0.5b (~400 МБ)
    public String aiUrl = "http://127.0.0.1:11434";   // адрес локального Ollama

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
                    // ИИ-поля: в старых конфигах их нет (Gson дал null/false) — аккуратно,
                    // чтобы апгрейд 0.5.0 → 0.6.0 не отключил мозг молча
                    this.aiEnabled = parsed.aiEnabled == null ? Boolean.TRUE : parsed.aiEnabled;
                    this.aiModel = parsed.aiModel == null || parsed.aiModel.isEmpty()
                            ? "qwen2.5:0.5b" : parsed.aiModel;
                    this.aiUrl = parsed.aiUrl == null || parsed.aiUrl.isEmpty()
                            ? "http://127.0.0.1:11434" : parsed.aiUrl;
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
