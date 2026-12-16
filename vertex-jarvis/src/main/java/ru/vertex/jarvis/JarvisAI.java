package ru.vertex.jarvis;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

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

    /** Системная роль модели: короткие реплики дворецкого, по-русски. */
    private static final String SYSTEM =
            "Ты — Джарвис, ИИ-компаньон игрока в Minecraft, умный и вежливый, как дворецкий "
            + "Тони Старка. Отвечай по-русски ОДНОЙ короткой фразой (максимум 140 символов), "
            + "по сути обстановки. Не задавай вопросов, не используй кавычки, списки и эмодзи.";

    private static volatile boolean available = false;  // Ollama отвечает
    private static volatile boolean busy = false;       // сеть занята (зонд или запрос)
    private static volatile String pendingReply = null; // готовый ответ (забирает рендер-поток)
    private static volatile long lastProbe = 0;
    private static volatile String lastError = "";
    private static volatile boolean everOk = false;     // чтобы залогировать подключение один раз

    public static boolean isAvailable() { return available; }

    /** Последняя ошибка связи с Ollama (для диагностики, не для игры). */
    public static String getLastError() { return lastError; }

    /** Забрать готовый ответ ИИ (или null). Вызывается из рендер-потока: без блокировок. */
    public static String pollReply() {
        String r = pendingReply;
        pendingReply = null;
        return r;
    }

    /** Проверка связи (GET /api/tags): при недоступности раз в 60 с, при живой связи раз в 5 мин. */
    public static void ensureProbed(final String baseUrl) {
        if (busy || baseUrl == null || baseUrl.isEmpty()) return;
        long now = System.currentTimeMillis();
        if (now - lastProbe < (available ? 300000L : 60000L)) return;
        lastProbe = now;
        busy = true;
        Thread th = new Thread("VertexJarvis-AI-probe") {
            @Override
            public void run() {
                boolean wasOk = everOk;
                try {
                    HttpURLConnection c = (HttpURLConnection) new URL(baseUrl + "/api/tags").openConnection();
                    c.setConnectTimeout(1500);
                    c.setReadTimeout(2500);
                    int code = c.getResponseCode();
                    if (code == 200) {
                        available = true;
                        lastError = "";
                        if (!everOk) {
                            everOk = true;
                            JarvisMod.LOGGER.info("[vertexjarvis] ИИ-мозг подключён (Ollama: {})", baseUrl);
                        }
                    } else {
                        available = false;
                        lastError = "HTTP " + code;
                        if (wasOk) JarvisMod.LOGGER.warn("[vertexjarvis] Ollama недоступен: HTTP {}", code);
                    }
                } catch (Throwable t) {
                    available = false;
                    lastError = t.toString();
                    if (wasOk) JarvisMod.LOGGER.warn("[vertexjarvis] Ollama недоступен: {}", t.toString());
                } finally {
                    busy = false;
                }
            }
        };
        th.setDaemon(true);
        th.start();
    }

    /** Спросить ИИ о ситуации (POST /api/chat). Ответ придёт асинхронно в pollReply(). */
    public static void requestThought(final String baseUrl, final String model, final String situation) {
        if (busy || !available || baseUrl == null || baseUrl.isEmpty()) return;
        busy = true;
        Thread th = new Thread("VertexJarvis-AI") {
            @Override
            public void run() {
                try {
                    String body = "{\"model\":\"" + jesc(model == null || model.isEmpty() ? "qwen2.5:0.5b" : model)
                            + "\",\"messages\":["
                            + "{\"role\":\"system\",\"content\":\"" + jesc(SYSTEM) + "\"},"
                            + "{\"role\":\"user\",\"content\":\"" + jesc(situation) + "\"}],"
                            + "\"stream\":false,"
                            + "\"options\":{\"num_predict\":80,\"temperature\":0.7}}";
                    byte[] data = body.getBytes(StandardCharsets.UTF_8);
                    HttpURLConnection c = (HttpURLConnection) new URL(baseUrl + "/api/chat").openConnection();
                    c.setConnectTimeout(2000);
                    c.setReadTimeout(120000); // слабый CPU: маленькая модель может думать подольше
                    c.setRequestMethod("POST");
                    c.setDoOutput(true);
                    c.setRequestProperty("Content-Type", "application/json");
                    try (OutputStream os = c.getOutputStream()) {
                        os.write(data);
                    }
                    int code = c.getResponseCode();
                    if (code != 200) {
                        readQuietly(code >= 400 ? c.getErrorStream() : c.getInputStream());
                        available = false;
                        lastError = "chat HTTP " + code;
                        return;
                    }
                    String text;
                    try (InputStream in = c.getInputStream()) {
                        text = readAll(in);
                    }
                    String content = extractContent(text);
                    if (content != null) {
                        content = content.replace('\n', ' ').replace('\r', ' ').trim();
                        if (content.length() > 200) content = content.substring(0, 200);
                        if (!content.isEmpty()) {
                            pendingReply = content;
                            lastError = "";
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

    /** Достаёт ПОСЛЕДНЕЕ поле "content" из JSON-ответа Ollama (ручной парсер, без зависимостей). */
    private static String extractContent(String json) {
        if (json == null) return null;
        int i = json.lastIndexOf("\"content\"");
        if (i < 0) return null;
        int a = json.indexOf('"', i + 9);
        if (a < 0) return null;
        StringBuilder sb = new StringBuilder(64);
        for (int k = a + 1; k < json.length(); k++) {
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
