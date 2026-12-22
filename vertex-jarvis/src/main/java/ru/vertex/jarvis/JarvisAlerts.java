package ru.vertex.jarvis;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Calendar;
import java.util.Locale;

/**
 * JarvisAlerts 0.12.5 — модуль тревог Украины (воздушные тревоги по областям).
 *
 * Источник: https://ubilling.net.ua/aerialalerts/?raw — открытый JSON, без ключей
 * и регистрации. Опрос раз в 30 секунд (2 запроса/мин — щадяще для сервиса),
 * всё в daemon-потоке: рендер-поток и FPS не трогает.
 *
 * ЧТО УМЕЕМ (честно):
 *  - «напор» тревог = стороны света, куда смотрит большинство активных тревог
 *    относительно области игрока (сектора C/СВ/В/...). Траекторий ракет/дронов
 *    в открытых API НЕТ — это направление давления тревог, не ударов.
 *  - «рядом» = тревожные области с центроидом в ~350 км от области игрока (гаверсинус).
 *  - прогноз риска — JarvisNet2 (нейросеть с нуля), эвристика, не предсказание.
 *  - покрытие ТОЛЬКО Украина: публичной карты тревог для других стран нет.
 *
 * Анализатор языка: модуль включается только при русской системе (Locale "ru"),
 * как просил сэр — реплики на русском.
 *
 * Никакого Minecraft-API — версия-иммунно полностью.
 */
final class JarvisAlerts {
    private JarvisAlerts() {
    }

    private static final String API = "https://ubilling.net.ua/aerialalerts/?raw";
    private static final long POLL_MS = 30000;
    private static final double NEAR_KM = 350.0;

    /**
     * 27 областей: [UA-имя (точно как в API), RU-имя, широта, долгота центроида].
     */
    private static final String[][] REGIONS = {
            {"АР Крим", "Крым", "45.30", "34.40"},
            {"Севастополь", "Севастополь", "44.60", "33.50"},
            {"Вінницька область", "Винницкая", "49.23", "28.48"},
            {"Волинська область", "Волынская", "51.20", "24.70"},
            {"Дніпропетровська область", "Днепропетровская", "48.46", "35.05"},
            {"Донецька область", "Донецкая", "48.00", "37.80"},
            {"Житомирська область", "Житомирская", "50.25", "28.66"},
            {"Закарпатська область", "Закарпатская", "48.40", "22.70"},
            {"Запорізька область", "Запорожская", "47.60", "35.20"},
            {"Івано-Франківська область", "Ивано-Франковская", "48.90", "24.70"},
            {"Київська область", "Киевская", "50.45", "30.50"},
            {"Кіровоградська область", "Кировоградская", "48.50", "32.26"},
            {"Луганська область", "Луганская", "48.60", "39.30"},
            {"Львівська область", "Львовская", "49.80", "24.00"},
            {"Миколаївська область", "Николаевская", "47.00", "32.50"},
            {"Одеська область", "Одесская", "46.50", "30.70"},
            {"Полтавська область", "Полтавская", "49.60", "34.55"},
            {"Рівненська область", "Ровенская", "50.60", "26.25"},
            {"Сумська область", "Сумская", "50.90", "34.80"},
            {"Тернопільська область", "Тернопольская", "49.55", "25.60"},
            {"Харківська область", "Харьковская", "50.00", "36.25"},
            {"Херсонська область", "Херсонская", "46.60", "33.60"},
            {"Хмельницька область", "Хмельницкая", "49.40", "26.98"},
            {"Черкаська область", "Черкасская", "49.40", "32.00"},
            {"Чернівецька область", "Черновицкая", "48.30", "25.90"},
            {"Чернігівська область", "Черниговская", "51.20", "31.30"},
            {"м. Київ", "Киев", "50.45", "30.52"},
    };

    private static final String[] DIRS = {
            "север", "северо-восток", "восток", "юго-восток",
            "юг", "юго-запад", "запад", "северо-запад"
    };

    // ---- состояние (poll-паттерн: рендер-поток только читает) ----
    private static volatile boolean started;
    private static volatile boolean running;      // 0.12.6: живой перезапуск из вотчера конфига
    private static volatile boolean ready;
    private static volatile boolean apiOk;
    private static volatile int myIdx = -1;
    private static volatile int total;      // активных областей на тревоге
    private static volatile int near;       // тревожных рядом (≤350 км)
    private static volatile int myStatus;   // 0 = тихо, 1 = тревога
    private static volatile int myYellow;   // 1 = жёлтый уровень в моей области
    private static volatile String pressure = "";   // «напор»: стороны света
    private static volatile String event;   // one-shot событие для speak()
    private static boolean lastMy;          // только daemon-поток
    private static long lastForecast;       // 0.12.6: антидребезг прогноза (раз в 10 мин)

    /** Запуск из JarvisMod.onInitializeClient. Сам проверяет конфиг и язык. */
    static void start() {
        restartIfNeeded();
    }

    /** 0.12.6: живое применение настроек из меню VertexCore (файл vertex-jarvis.json переписан).
     *  Если область/выключатель не поменялись — ничего не делает. */
    static synchronized void restartIfNeeded() {
        if (JarvisMod.CONFIG.aiAlerts != Boolean.TRUE) {
            stopLoop();
            return;
        }
        String reg = JarvisMod.CONFIG.aiRegion;
        if (reg == null || reg.trim().isEmpty()) {
            stopLoop();
            return;
        }
        // анализатор языка: только русская система (язык ОС, не настройка игры)
        if (!"ru".equals(Locale.getDefault().getLanguage())) {
            stopLoop();
            return;
        }
        int idx = resolveRegion(reg);
        if (idx < 0) {
            stopLoop();
            JarvisMod.LOGGER.warn("[vertexjarvis] область '{}' не нашёл в списке тревог UA — модуль тревог выключен", reg);
            return;
        }
        if (started && idx == myIdx && running) return; // без изменений
        myIdx = idx;
        started = true;
        running = true;
        Thread t = new Thread(JarvisAlerts::loop, "vertexjarvis-alerts");
        t.setDaemon(true);
        t.start();
        JarvisMod.LOGGER.info("[vertexjarvis] тревоги UA: моя область — {} (опрос 1 раз в 30 с).", REGIONS[idx][1]);
    }

    private static void stopLoop() {
        running = false;
        started = false;
        ready = false;
    }

    /** Одноразовое событие (объявление/отбой тревоги в моей области) или null. */
    static String pollEvent() {
        String e = event;
        event = null;
        return e;
    }

    /** Строка тревог для доклада по J (после погоды) или null. */
    static String reportLine() {
        if (!started) return null;
        if (!ready) return apiOk ? null : " Тревоги: данные недоступны.";
        StringBuilder sb = new StringBuilder(160);
        sb.append(" Тревоги UA: активных ").append(total)
                .append(", моя: ").append(myStatus == 1 ? "ТРЕВОГА" : "тихо")
                .append(", рядом: ").append(near);
        if (pressure.isEmpty()) sb.append(", напор: нет явного");
        else sb.append(", напор: ").append(pressure);
        // 0.12.6: прогноз риска — можно выключить (aiPredict)
        if (JarvisMod.CONFIG.aiPredict == Boolean.TRUE)
            sb.append(", риск тревоги: ").append(Math.round(riskNow() * 100)).append("%.");
        else sb.append(".");
        return sb.toString();
    }

    private static float riskNow() {
        int h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        double w = 0.5 + 0.5 * Math.cos(2 * Math.PI * (h - 1.5) / 24.0);
        if (w < 0) w = 0;
        w = Math.pow(w, 1.3);
        // 0.12.6: чувствительность входов из настроек (0…2, умножаем входы сети)
        double nm = JarvisMod.CONFIG.aiNight == null ? 1.0 : JarvisMod.CONFIG.aiNight;
        double rm = JarvisMod.CONFIG.aiNear == null ? 1.0 : JarvisMod.CONFIG.aiNear;
        double ym = JarvisMod.CONFIG.aiYellow == null ? 1.0 : JarvisMod.CONFIG.aiYellow;
        return JarvisNet2.risk((float) (w * nm), total, (float) (near * rm), (float) (myYellow * ym));
    }

    // ================= daemon-цикл =================

    private static void loop() {
        try {
            Thread.sleep(2500);
        } catch (InterruptedException ignored) {
            return;
        }
        while (running) {
            poll();
            try {
                Thread.sleep(POLL_MS);
            } catch (InterruptedException ignored) {
                return;
            }
        }
    }

    private static void poll() {
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(API).openConnection();
            c.setConnectTimeout(10000);
            c.setReadTimeout(10000);
            c.setRequestProperty("User-Agent", "VerteXJarvis/0.12.5");
            StringBuilder sb = new StringBuilder(8192);
            try (BufferedReader r = new BufferedReader(
                    new InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) sb.append(line);
            }
            JsonObject root = JsonParser.parseString(sb.toString()).getAsJsonObject();
            JsonObject raw = root.getAsJsonObject("raw");
            if (raw == null) throw new IllegalStateException("нет поля raw");

            boolean[] snap = new boolean[REGIONS.length];
            boolean[] yel = new boolean[REGIONS.length];
            int tot = 0;
            for (int i = 0; i < REGIONS.length; i++) {
                JsonObject st = raw.getAsJsonObject(REGIONS[i][0]);
                if (st == null) continue;
                if (st.has("enabled") && st.get("enabled").isJsonPrimitive()
                        && st.get("enabled").getAsBoolean()) {
                    snap[i] = true;
                    tot++;
                }
                if (st.has("alert_level") && st.get("alert_level").isJsonPrimitive()
                        && "yellow".equals(st.get("alert_level").getAsString())) {
                    yel[i] = true;
                }
            }

            int mi = myIdx;
            int nr = 0;
            int[] buckets = new int[8];
            double myLat = Double.parseDouble(REGIONS[mi][2]);
            double myLon = Double.parseDouble(REGIONS[mi][3]);
            for (int i = 0; i < REGIONS.length; i++) {
                if (!snap[i] || i == mi) continue;
                double lat = Double.parseDouble(REGIONS[i][2]);
                double lon = Double.parseDouble(REGIONS[i][3]);
                double km = haversine(myLat, myLon, lat, lon);
                if (km <= NEAR_KM) nr++;
                buckets[bearingBucket(myLat, myLon, lat, lon)]++;
            }
            // «напор»: 1-2 самых населённых сектора
            int b1 = -1, b2 = -1;
            for (int b = 0; b < 8; b++) {
                if (buckets[b] <= 0) continue;
                if (b1 < 0 || buckets[b] > buckets[b1]) {
                    b2 = b1;
                    b1 = b;
                } else if (b2 < 0 || buckets[b] > buckets[b2]) {
                    b2 = b;
                }
            }
            StringBuilder pr = new StringBuilder(32);
            if (b1 >= 0) {
                pr.append(DIRS[b1]);
                if (b2 >= 0) pr.append(", ").append(DIRS[b2]);
            }

            boolean myNow = snap[mi];
            if (ready && myNow != lastMy) {
                // 0.12.7: сирена только при НАЧАЛЕ тревоги (как у реальных уличных сирен), не при отбое.
                // JarvisSiren сам проверит настройку aiSiren и играет в daemon-потоке.
                if (myNow) JarvisSiren.play();
                event = myNow
                        ? (Math.random() < 0.5
                           ? "Сэр, в вашем регионе объявлена воздушная тревога — в укрытие!"
                           : "Сэр, тревога в вашем регионе! Крипова — в укрытие, сэр!")
                        : (Math.random() < 0.5
                           ? "Сэр, тревога в вашем регионе отменена. Отбой."
                           : "Сэр, отбой воздушной тревоги в вашем регионе. Дышите ровно, сэр.");
            }
            lastMy = myNow;

            total = tot;
            near = nr;
            myStatus = myNow ? 1 : 0;
            myYellow = yel[mi] ? 1 : 0;
            pressure = pr.toString();
            apiOk = true;
            ready = true;

            // 0.12.6: предупреждение по прогнозу JarvisNet2 (порог из настроек, не чаще раза в 10 мин)
            if (JarvisMod.CONFIG.aiPredict == Boolean.TRUE && !myNow) {
                int pct = Math.round(riskNow() * 100);
                int say = JarvisMod.CONFIG.aiPredictSay == null ? 70 : JarvisMod.CONFIG.aiPredictSay;
                long nowMs = System.currentTimeMillis();
                if (pct >= say && nowMs - lastForecast > 600000) {
                    lastForecast = nowMs;
                    event = Math.random() < 0.5
                            ? "Сэр, прогноз: риск тревоги " + pct + "%. Возможно, скоро объявят — держись готовым."
                            : "Сэр, анализатор нервничает: риск " + pct + "%. Крипова — будь наготове, сэр!";
                }
            }
        } catch (Throwable t) {
            apiOk = false;
            JarvisMod.LOGGER.warn("[vertexjarvis] тревоги UA не прочитаны: {}", t.toString());
        }
    }

    // ================= геометрия (чистая Java) =================

    private static double haversine(double lat1, double lon1, double lat2, double lon2) {
        double f1 = Math.toRadians(lat1), f2 = Math.toRadians(lat2);
        double df = Math.toRadians(lat2 - lat1), dl = Math.toRadians(lon2 - lon1);
        double a = Math.sin(df / 2) * Math.sin(df / 2)
                + Math.cos(f1) * Math.cos(f2) * Math.sin(dl / 2) * Math.sin(dl / 2);
        return 6371.0 * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }

    private static int bearingBucket(double lat1, double lon1, double lat2, double lon2) {
        double f1 = Math.toRadians(lat1), f2 = Math.toRadians(lat2);
        double dl = Math.toRadians(lon2 - lon1);
        double y = Math.sin(dl) * Math.cos(f2);
        double x = Math.cos(f1) * Math.sin(f2) - Math.sin(f1) * Math.cos(f2) * Math.cos(dl);
        double b = Math.toDegrees(Math.atan2(y, x));
        if (b < 0) b += 360;
        return (int) Math.floor(((b + 22.5) % 360) / 45.0) % 8;
    }

    /** Ищет область по русскому или украинскому имени (регистр не важен, «область» можно опустить). */
    private static int resolveRegion(String q) {
        String s = q.trim().toLowerCase(Locale.ROOT);
        for (String cut : new String[]{"область", "обл.", "обл"}) {
            s = s.replace(cut, "").trim();
        }
        if (s.isEmpty()) return -1;
        for (int i = 0; i < REGIONS.length; i++) {
            String ru = REGIONS[i][1].toLowerCase(Locale.ROOT);
            String ua = REGIONS[i][0].toLowerCase(Locale.ROOT);
            if (ru.contains(s) || s.contains(ru) || ua.contains(s) || s.contains(ua)) return i;
        }
        return -1;
    }
}
