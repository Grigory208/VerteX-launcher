package ru.vertex.jarvis;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * ИИ-мозг 0.6.0: подключение к локальной LLM через Ollama (по умолчанию
 * http://127.0.0.1:11434, модель qwen2.5:0.5b — ~400 МБ, тянет даже 2-ядерный CPU).
 *
 * Так делают все проверенные Джарвисы: мод «Jarvis: AI butler» (Ollama/OpenAI/Gemini),
 * ai-companion (llama.cpp/Ollama), CreatureChat (100+ провайдеров) и Python-ассистенты
 * (wake word → STT → Ollama → TTS). Мы берём ту же схему: ситуация с поля боя → LLM →
 * реплика. Если Ollama не запущен — Джарвис честно живёт на правилах (think 0.5.0).
 *
 * Чистая java.net — НИ ОДНОЙ ссылки на Minecraft, версия-иммунно (dualcheck: 0 BAD).
 * Бережно к слабому ПК: вся сеть в daemon-потоке (один запрос за раз), из кадра —
 * только pollReply() и isAvailable() (без блокировок и аллокаций в кадре).
 */
public final class JarvisAI {
    private JarvisAI() {}

    /** Системная роль модели: короткие реплики помощника, по-русски. */
    private static final String SYSTEM =
            "Ты — Джарвис, вежливый ИИ-дворецкий игрока в Minecraft, в стиле Тони Старка. "
            + "Отвечай по-русски ОДНОЙ короткой фразой (максимум 140 символов), по сути обстановки. "
            + "Обращайся «сэр», вежливо, лёгкий юмор уместен; иногда вставляй сленг — «стремно», «крипова», «кринжово». "
            + "Не задавай вопросов, не используй кавычки, списки и эмодзи.";

    private static volatile boolean available = false;  // Ollama отвечает
    private static volatile boolean busy = false;       // сеть занята (зонд или запрос)
    private static volatile String pendingReply = null; // готовый ответ (забирает рендер-поток)
    private static volatile long lastProbe = 0;
    private static volatile String lastError = "";
    private static volatile boolean everOk = false;     // чтобы залогировать подключение один раз

    /** Поле "content": "..." в ответе (один парсер и для Ollama, и для OpenAI-совместимых;
     *  "reasoning_content" не совпадает — перед content нет кавычки). */
    private static final Pattern CONTENT = Pattern.compile("\"content\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"");

    public static boolean isAvailable() { return available; }

    /** Последняя ошибка связи с Ollama (для диагностики, не для игры). */
    public static String getLastError() { return lastError; }

    /** Забрать готовый ответ ИИ (или null). Вызывается из рендер-потока: без блокировок. */
    public static String pollReply() {
        String r = pendingReply;
        pendingReply = null;
        return r;
    }

    /**
     * 0.8.0 ПРОЦЕССОРНЫЙ ПРЕДОХРАНИТЕЛЬ: загрузка CPU всей системы 0..1
     * (com.sun.management.OperatingSystemMXBean.getCpuLoad — JDK-API, не Minecraft,
     * версия-иммунно). Если ПК занят сильнее aiCpuMax — Джарвис НЕ будит модель и
     * отвечает правилами: игра важнее размышлений. -1 = ОС не даёт измерить.
     */
    public static double systemLoad() {
        try {
            java.lang.management.OperatingSystemMXBean os =
                    java.lang.management.ManagementFactory.getOperatingSystemMXBean();
            if (os instanceof com.sun.management.OperatingSystemMXBean sun) {
                double v = sun.getCpuLoad();
                if (v >= 0.0 && v <= 1.0) return v;
            }
        } catch (Throwable ignored) {
        }
        return -1.0;
    }

    /** Провайдер — облако? (все OpenAI-совместимые — один и тот же код запроса) */
    private static boolean isCloud(String provider) {
        String p = provider == null ? "ollama" : provider.toLowerCase();
        return p.equals("groq") || p.equals("openrouter") || p.equals("mistral")
                || p.equals("gemini") || p.equals("openai");
    }

    /** 0.12.1: KoboldCpp — локальный рантайм GGUF, ОДИН .exe без установки (легче Ollama);
     *  OpenAI-совместимый /v1/chat/completions на http://127.0.0.1:5001, без ключа. */
    private static boolean isKobold(String provider) {
        return provider != null && provider.toLowerCase().equals("kobold");
    }

    /** Полный URL запроса для провайдера. */
    private static String endpointFor(String provider, String localUrl) {
        String p = provider == null ? "ollama" : provider.toLowerCase();
        if (p.equals("groq")) return "https://api.groq.com/openai/v1/chat/completions";
        if (p.equals("openrouter")) return "https://openrouter.ai/api/v1/chat/completions";
        if (p.equals("mistral")) return "https://api.mistral.ai/v1/chat/completions";
        if (p.equals("gemini")) return "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions";
        if (p.equals("openai")) return "https://api.openai.com/v1/chat/completions";
        if (p.equals("kobold")) return (localUrl == null || localUrl.isEmpty()
                ? "http://127.0.0.1:5001" : localUrl) + "/v1/chat/completions";
        return (localUrl == null || localUrl.isEmpty() ? "http://127.0.0.1:11434" : localUrl) + "/api/chat";
    }

    /**
     * Проверка связи: Ollama — GET /api/tags (60 с при недоступности / 5 мин при живой);
     * облако с ключом — считаем доступным (ошибку увидим при первом запросе);
     * облако без ключа — честно «нет ИИ».
     */
    public static void ensureProbed(final String provider, final String baseUrl, final String apiKey) {
        if (busy) return;
        if (isCloud(provider)) {
            boolean ok = apiKey != null && !apiKey.isEmpty();
            if (ok && !everOk) {
                everOk = true;
                JarvisMod.LOGGER.info("[vertexjarvis] ИИ-мозг подключён (облако: {})", provider);
            }
            if (!ok && everOk) {
                everOk = false;
                JarvisMod.LOGGER.warn("[vertexjarvis] провайдер {} задан, но aiKey пуст", provider);
            }
            available = ok;
            lastError = ok ? "" : "нет API-ключа (aiKey)";
            return;
        }
        final boolean kb = isKobold(provider);
        // KoboldCpp можно не указывать aiUrl — по умолчанию его порт 5001
        final String url0 = (baseUrl == null || baseUrl.isEmpty())
                ? (kb ? "http://127.0.0.1:5001" : "") : baseUrl;
        if (url0.isEmpty()) return;
        long now = System.currentTimeMillis();
        if (now - lastProbe < (available ? 300000L : 60000L)) return;
        lastProbe = now;
        busy = true;
        Thread th = new Thread("VertexJarvis-AI-probe") {
            @Override
            public void run() {
                boolean wasOk = everOk;
                try {
                    // Ollama — GET /api/tags; KoboldCpp — GET /api/extra/version (любой ответ = жив)
                    HttpURLConnection c = (HttpURLConnection) new URL(
                            url0 + (kb ? "/api/extra/version" : "/api/tags")).openConnection();
                    c.setConnectTimeout(1500);
                    c.setReadTimeout(2500);
                    int code = c.getResponseCode();
                    if (code == 200 || (kb && code > 0)) {
                        available = true;
                        lastError = "";
                        if (!everOk) {
                            everOk = true;
                            JarvisMod.LOGGER.info("[vertexjarvis] ИИ-мозг подключён ({}: {})",
                                    kb ? "KoboldCpp" : "Ollama", url0);
                        }
                    } else {
                        available = false;
                        lastError = "HTTP " + code;
                        if (wasOk) JarvisMod.LOGGER.warn("[vertexjarvis] локальный ИИ недоступен: HTTP {}", code);
                    }
                } catch (Throwable t) {
                    available = false;
                    lastError = t.toString();
                    if (wasOk) JarvisMod.LOGGER.warn("[vertexjarvis] локальный ИИ недоступен: {}", t.toString());
                } finally {
                    busy = false;
                }
            }
        };
        th.setDaemon(true);
        th.start();
    }

    /** 0.11.0: прямой вопрос игрока через /джарвис (см. ChatCommandMixin).
     *  false — мозг занят предыдущим запросом или недоступен. */
    public static boolean ask(final String provider, final String baseUrl, final String model,
                              final String apiKey, final String question) {
        if (busy || !available) return false;
        requestThought(provider, baseUrl, model, apiKey, "Вопрос сэра: " + question);
        return true;
    }

    /** Спросить ИИ о ситуации. Ответ придёт асинхронно в pollReply().
     *  Формат: Ollama — /api/chat с options; облако — OpenAI-совместимый chat/completions
     *  с Authorization: Bearer (у Groq/OpenRouter/Mistral/Gemini/OpenAI он одинаковый). */
    public static void requestThought(final String provider, final String baseUrl, final String model,
                                      final String apiKey, final String situation) {
        if (busy || !available) return;
        final boolean cloud = isCloud(provider);
        final boolean kb = isKobold(provider);
        final String url = endpointFor(provider, baseUrl);
        busy = true;
        Thread th = new Thread("VertexJarvis-AI") {
            @Override
            public void run() {
                final long t0 = System.currentTimeMillis(); // 0.12.0: телеметрия (учёт времени мысли)
                try {
                    String m = model == null || model.isEmpty()
                            ? (cloud ? "llama-3.1-8b-instant" : kb ? "koboldcpp" : "qwen2.5:0.5b") : model;
                    String body = "{\"model\":\"" + jesc(m)
                            + "\",\"messages\":["
                            + "{\"role\":\"system\",\"content\":\"" + jesc(SYSTEM) + "\"},"
                            + "{\"role\":\"user\",\"content\":\"" + jesc(situation) + "\"}],";
                    if (cloud || kb) { // KoboldCpp понимает OpenAI-формат (max_tokens), ключ не нужен
                        body = body + "\"max_tokens\":80,\"temperature\":0.7,\"stream\":false}";
                    } else {
                        body = body + "\"stream\":false,"
                                + "\"options\":{\"num_predict\":80,\"temperature\":0.7}}";
                    }
                    byte[] data = body.getBytes(StandardCharsets.UTF_8);
                    HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                    c.setConnectTimeout(cloud ? 5000 : 2000);
                    c.setReadTimeout(cloud ? 45000 : 120000); // слабый CPU: локальной модели можно думать подольше
                    c.setRequestMethod("POST");
                    c.setDoOutput(true);
                    c.setRequestProperty("Content-Type", "application/json");
                    if (cloud && apiKey != null && !apiKey.isEmpty()) {
                        c.setRequestProperty("Authorization", "Bearer " + apiKey);
                    }
                    try (OutputStream os = c.getOutputStream()) {
                        os.write(data);
                    }
                    int code = c.getResponseCode();
                    if (code != 200) {
                        readQuietly(code >= 400 ? c.getErrorStream() : c.getInputStream());
                        available = false;
                        everOk = false;
                        lastError = "chat HTTP " + code + (code == 401 ? " (неверный API-ключ)"
                                : code == 429 ? " (лимит запросов, позже повторю)" : "");
                        return;
                    }
                    String text;
                    try (InputStream in = c.getInputStream()) {
                        text = readAll(in);
                    }
                    String content = extractContent(text);
                    if (content != null) {
                        // 0.12.2: Qwen3 может прислать блок размышлений <think>…</think —
                        // срезаем (регэксп только на событии ответа, не в кадре)
                        content = content.replaceAll("(?s)<think>.*?</think", "").trim();
                        content = content.replace('\n', ' ').replace('\r', ' ').trim();
                        if (content.length() > 200) content = content.substring(0, 200);
                        if (!content.isEmpty()) {
                            pendingReply = content;
                            lastError = "";
                            JarvisMemory.countThought(System.currentTimeMillis() - t0); // 0.12.0
                            return;
                        }
                    }
                    available = false;
                    lastError = "пустой ответ модели";
                } catch (Throwable t) {
                    available = false;
                    lastError = t.toString();
                } finally {
                    busy = false;
                }
            }
        };
        th.setDaemon(true);
        th.start();
    }

    /** Достаёт ПОСЛЕДНЕЕ поле "content" из JSON-ответа (Ollama и OpenAI-совместимые;
     *  регэксп один — "reasoning_content" не матчится: перед content там нет кавычки). */
    private static String extractContent(String json) {
        if (json == null) return null;
        Matcher mo = CONTENT.matcher(json);
        String raw = null;
        int gs = -1, ge = -1;
        while (mo.find()) { raw = mo.group(1); gs = mo.start(1); ge = mo.end(1); }
        if (raw == null) return null;
        StringBuilder sb = new StringBuilder(64);
        for (int k = gs; k < ge; k++) {
            char ch = json.charAt(k);
            if (ch == '"') return sb.toString();
            if (ch == '\\') {
                k++;
                if (k >= json.length()) break;
                char e = json.charAt(k);
                if (e == 'n') sb.append(' ');
                else if (e == 't') sb.append(' ');
                else if (e == 'r') { /* пропустить */ }
                else if (e == 'u') {
                    if (k + 4 < json.length()) {
                        try {
                            sb.append((char) Integer.parseInt(json.substring(k + 1, k + 5), 16));
                            k += 4;
                        } catch (NumberFormatException ignored) {
                        }
                    }
                } else sb.append(e);
            } else sb.append(ch);
        }
        return sb.toString();
    }

    /** Экранирование строки для JSON-запроса (контролируемая кодировка, кириллица — как есть). */
    private static String jesc(String s) {
        StringBuilder sb = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"') sb.append("\\\"");
            else if (c == '\\') sb.append("\\\\");
            else if (c == '\n' || c == '\r' || c == '\t') sb.append(' ');
            else if (c < 0x20) sb.append(' ');
            else sb.append(c);
        }
        return sb.toString();
    }

    private static void readQuietly(InputStream in) {
        if (in == null) return;
        try (InputStream i = in) {
            byte[] buf = new byte[512];
            while (i.read(buf) >= 0) { /* слить и закрыть */ }
        } catch (Throwable ignored) {
        }
    }

    private static String readAll(InputStream in) throws Exception {
        StringBuilder sb = new StringBuilder(1024);
        byte[] buf = new byte[2048];
        try (InputStream i = in) {
            int n;
            while ((n = i.read(buf)) >= 0) {
                sb.append(new String(buf, 0, n, StandardCharsets.UTF_8));
            }
        }
        return sb.toString();
    }
}
