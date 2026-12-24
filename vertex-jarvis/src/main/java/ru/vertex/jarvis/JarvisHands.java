package ru.vertex.jarvis;

import net.fabricmc.loader.api.FabricLoader;

import javax.imageio.ImageIO;
import java.awt.GraphicsDevice;
import java.awt.GraphicsEnvironment;
import java.awt.Rectangle;
import java.awt.Robot;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * JarvisHands 0.10.0 — «руки» Джарвиса: перенос возможностей Python-Джарвисов
 * на чистую Java. Никаких сторонних установок (без Python и библиотек) —
 * только JDK: java.awt.Robot, ImageIO, java.net. Всё в daemon-потоках,
 * результат забирается poll-ом из рендер-потока (как JarvisAI.pollReply).
 *
 * Умеет:
 *  - скриншот всего экрана (Ctrl+Shift+J) → screenshots/jarvis-*.png;
 *  - погода по городу из конфига (aiCity) — open-meteo.com, бесплатно,
 *    без API-ключа, кэш 10 минут;
 *  - текущее время.
 *
 * ЧЕСТНО не переносим из Python-Джарвисов:
 *  - wake word и распознавание речи (STT): настоящая STT — модель на
 *    сотни МБ и проценты CPU, на слабый ПК не влезает (микрофон у нас
 *    работает как громкость — VoiceMonitor);
 *  - запуск программ и управление громкостью: чистая Java этого не умеет,
 *    а сторонние библиотеки и хрупкие вызовы ОС — не наш путь.
 */
final class JarvisHands {
    private JarvisHands() {
    }

    // ================= скриншот (java.awt.Robot — чистая Java, не Minecraft-API) =================
    private static volatile String shotResult = null;
    private static volatile boolean shooting = false;

    /** Готовый результат снимка (или null); забирается рендер-потоком. */
    static String pollShot() {
        String s = shotResult;
        shotResult = null;
        return s;
    }

    /** Снимок всего экрана — в daemon-потоке (Robot + PNG ~200 мс, кадр не дёргаем). */
    static void screenshot() {
        if (shooting) return;
        shooting = true;
        Thread t = new Thread(() -> {
            try {
                GraphicsDevice gd = GraphicsEnvironment.getLocalGraphicsEnvironment().getDefaultScreenDevice();
                Rectangle r = gd.getDefaultConfiguration().getBounds();
                BufferedImage img = new Robot(gd).createScreenCapture(r);
                Path dir = FabricLoader.getInstance().getGameDir().resolve("screenshots");
                Files.createDirectories(dir);
                Path out = dir.resolve("jarvis-"
                        + new SimpleDateFormat("yyyy-MM-dd-HH-mm-ss").format(new Date()) + ".png");
                ImageIO.write(img, "png", out.toFile());
                shotResult = "Сэр, снимок сохранён: " + out.getFileName();
            } catch (Throwable e) {
                shotResult = "Сэр, снимок не удался: " + e.getClass().getSimpleName();
            } finally {
                shooting = false;
            }
        }, "vertexjarvis-shot");
        t.setDaemon(true);
        t.start();
    }

    // ================= погода (open-meteo.com, без ключа, кэш 10 минут) =================
    private static volatile String weatherLine = null;
    private static volatile long weatherAt = 0;
    private static volatile boolean weatherBusy = false;

    /**
     * Строка погоды из кэша; если старше 10 минут (или пусто) — обновляет в фоне.
     * Возвращает то, что есть сейчас (null при первом запросе) — без блокировки кадра.
     */
    static String weather() {
        String city = JarvisMod.CONFIG.aiCity == null ? "" : JarvisMod.CONFIG.aiCity.trim();
        if (city.isEmpty()) return null;
        long now = System.currentTimeMillis();
        if (weatherLine != null && now - weatherAt < 600_000L) return weatherLine;
        if (weatherLine == null && weatherAt != 0) return null; // прошлый запрос не удался — тихо, повтор через 10 мин
        if (!weatherBusy) {
            weatherBusy = true;
            Thread t = new Thread(() -> {
                try {
                    weatherLine = fetchWeather(city);
                } catch (Throwable ignored) {
                    weatherLine = null;
                } finally {
                    weatherAt = System.currentTimeMillis();
                    weatherBusy = false;
                }
            }, "vertexjarvis-weather");
            t.setDaemon(true);
            t.start();
        }
        return weatherLine;
    }

    private static String fetchWeather(String city) throws Exception {
        String q = URLEncoder.encode(city, "UTF-8");
        // геокодинг: город → координаты (open-meteo, бесплатно, без ключа)
        String geo = httpGet("https://geocoding-api.open-meteo.com/v1/search?name=" + q
                + "&count=1&language=ru&format=json");
        double lat = num(geo, "latitude");
        double lon = num(geo, "longitude");
        if (Double.isNaN(lat) || Double.isNaN(lon)) return null;
        // текущая погода по координатам
        String fc = httpGet("https://api.open-meteo.com/v1/forecast?latitude=" + lat + "&longitude=" + lon
                + "&current=temperature_2m,weather_code");
        double temp = Math.round(num(fc, "temperature_2m"));
        if (Double.isNaN(temp)) return null;
        String name = city;
        Matcher m = Pattern.compile("\"name\"\\s*:\\s*\"([^\"]+)\"").matcher(geo);
        if (m.find()) name = m.group(1);
        int t = (int) temp;
        return "Погода в " + name + ": " + (t > 0 ? "+" : "") + t + "°, " + sky((int) num(fc, "weather_code")) + ".";
    }

    /** Код погоды open-meteo (WMO) → русское слово. */
    private static String sky(int code) {
        if (code == 0) return "ясно";
        if (code <= 2) return "переменная облачность";
        if (code == 3) return "облачно";
        if (code <= 48) return "туман";
        if (code <= 57) return "морось";
        if (code <= 67) return "дождь";
        if (code <= 77) return "снег";
        if (code <= 82) return "ливень";
        if (code <= 86) return "снегопад";
        return "гроза";
    }

    private static double num(String json, String key) {
        Matcher m = Pattern.compile("\"" + key + "\"\\s*:\\s*(-?\\d+(?:\\.\\d+)?)").matcher(json);
        return m.find() ? Double.parseDouble(m.group(1)) : Double.NaN;
    }

    private static String httpGet(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) URI.create(url).toURL().openConnection();
        c.setConnectTimeout(5000);
        c.setReadTimeout(5000);
        c.setRequestProperty("User-Agent", "vertexjarvis");
        try (InputStream in = c.getInputStream()) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            c.disconnect();
        }
    }

    /** Часы для доклада: «14:05». */
    static String clock() {
        return new SimpleDateFormat("HH:mm").format(new Date());
    }
}
