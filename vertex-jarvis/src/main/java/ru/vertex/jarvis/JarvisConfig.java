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

    // ===== ИИ-мозг 0.6.0+ (локальный Ollama; 0.7.0 — ещё и облако) =====
    public Boolean aiEnabled = Boolean.TRUE;          // пробовать LLM (Boolean, чтобы старые конфиги не отключали ИИ)
    public String aiProvider = "ollama";              // ollama | groq | openrouter | mistral | gemini | openai
    public String aiKey = "";                         // API-ключ облака (секрет! в файле на твоём ПК, никому не показывай)
    public String aiModel = "qwen2.5:0.5b";           // ollama: ollama pull qwen2.5:0.5b (~400 МБ); облако — имя модели провайдера
    public String aiUrl = "http://127.0.0.1:11434";   // адрес локального Ollama
    public Integer aiEverySec = 120;                  // 0.8.0: не чаще раза в N секунд думать ИИ (меньше нагрузка)
    public Double aiCpuMax = 0.90;                    // 0.8.0: предохранитель — если CPU системы занят сильнее, ИИ молчит (правила)
    public String aiCity = "";                        // 0.10.0: город для погоды в докладе (например "Москва"); пусто — без погоды
    public String aiRegion = "";                      // 0.12.5: область Украины игрока по-русски (например "Харьковская область"); пусто — тревоги выключены
    public Boolean aiAlerts = Boolean.TRUE;           // 0.12.5: модуль тревог UA (опрос ubilling.net.ua раз в 30 с, daemon-поток)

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
                    this.aiProvider = parsed.aiProvider == null || parsed.aiProvider.isEmpty()
                            ? "ollama" : parsed.aiProvider;
                    this.aiKey = parsed.aiKey == null ? "" : parsed.aiKey;
                    this.aiModel = parsed.aiModel == null || parsed.aiModel.isEmpty()
                            ? "qwen2.5:0.5b" : parsed.aiModel;
                    this.aiUrl = parsed.aiUrl == null || parsed.aiUrl.isEmpty()
                            ? "http://127.0.0.1:11434" : parsed.aiUrl;
                    // 0.8.0: примитивов нет в старом конфиге → Gson дал 0/null — чиним дефолтами
                    this.aiEverySec = (parsed.aiEverySec == null || parsed.aiEverySec < 30) ? 120 : parsed.aiEverySec;
                    this.aiCpuMax = (parsed.aiCpuMax == null || parsed.aiCpuMax <= 0.0 || parsed.aiCpuMax > 1.0)
                            ? 0.90 : parsed.aiCpuMax;
                    // 0.10.0: город для погоды (пусто — функции погоды нет)
                    this.aiCity = parsed.aiCity == null ? "" : parsed.aiCity;
                    // 0.12.5: тревоги UA
                    this.aiRegion = parsed.aiRegion == null ? "" : parsed.aiRegion;
                    this.aiAlerts = parsed.aiAlerts == null ? Boolean.TRUE : parsed.aiAlerts;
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
