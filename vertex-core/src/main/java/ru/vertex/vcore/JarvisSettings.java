package ru.vertex.vcore;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/**
 * Настройки VertexJarvis в меню VertexCore (вкладка «Джарвис», 1.0.8).
 *
 * ВАЖНО (условие сэра): вкладка существует ТОЛЬКО если мод VertexJarvis добавлен к запуску.
 * Нет Джарвиса — нет и настроек (проверка FabricLoader.isModLoaded).
 *
 * Моды НЕ связаны классами: VertexCore читает/пишет файл vertex-jarvis.json напрямую
 * (Gson JsonObject с сохранением чужих ключей — aiKey и всё незнакомое остаётся нетронутым).
 * VertexJarvis подхватывает изменения на лету своим вотчером (проверка mtime раз в 5 с).
 *
 * Никаких Minecraft-классов — версия-иммунно полностью (только Fabric Loader API + Gson).
 */
final class JarvisSettings {
    private JarvisSettings() {
    }

    // ---- виды строк ----
    private static final int K_BOOL = 0;   // вкл/выкл по клику
    private static final int K_ENUM = 1;   // цикл по списку
    private static final int K_NUM = 2;    // число: −/+ с шагом

    // индексы строк
    static final int R_ENABLED = 0, R_ORB = 1, R_VOICE = 2, R_BRAIN = 3, R_PROVIDER = 4, R_MODEL = 5,
            R_EVERY = 6, R_CPU = 7, R_CITY = 8, R_REGION = 9, R_ALERTS = 10,
            R_PREDICT = 11, R_SAY = 12, R_NIGHT = 13, R_NEAR = 14, R_YELLOW = 15, R_SIREN = 16, R_HOLO = 17;
    static final int ROWS = 18;

    private static final String[] IDS = {
            "enabled", "showOrb", "voice", "aiEnabled", "aiProvider", "aiModel",
            "aiEverySec", "aiCpuMax", "aiCity", "aiRegion", "aiAlerts",
            "aiPredict", "aiPredictSay", "aiNight", "aiNear", "aiYellow", "aiSiren", "holo"
    };
    private static final String[] LABELS = {
            "Джарвис активен", "Шар у плеча", "Голос (громкость)", "Мозг (ИИ)", "Провайдер ИИ", "Модель ИИ",
            "Думать не чаще", "CPU-лимит мозга", "Погода (город)", "Область тревог UA", "Тревоги UA",
            "Прогноз риска", "Говорить при риске", "Чувств. ночь", "Чувств. соседи", "Чувств. жёлтый", "Сирена", "Голограмма в мире"
    };
    private static final int[] KINDS = {
            K_BOOL, K_BOOL, K_BOOL, K_BOOL, K_ENUM, K_ENUM,
            K_NUM, K_NUM, K_ENUM, K_ENUM, K_BOOL,
            K_BOOL, K_NUM, K_NUM, K_NUM, K_NUM, K_BOOL, K_BOOL
    };
    // параметры числовых строк: {мин, макс, шаг}
    private static final double[][] NUMS = {
            {0, 0, 0}, {0, 0, 0}, {0, 0, 0}, {0, 0, 0}, {0, 0, 0}, {0, 0, 0},
            {30, 600, 30}, {0.50, 1.00, 0.05}, {0, 0, 0}, {0, 0, 0}, {0, 0, 0},
            {0, 0, 0}, {50, 95, 5}, {0, 2, 0.25}, {0, 2, 0.25}, {0, 2, 0.25}, {0, 0, 0},
            {0, 0, 0}
    };

    // ---- списки для циклов ----
    private static final String[] PROVIDERS = {"ollama", "kobold", "groq", "openrouter", "mistral", "gemini", "openai"};
    private static final String[][] MODELS = { // по индексу провайдера
            {"qwen2.5:0.5b", "qwen3:0.6b", "vertexjarvis", "qwen2.5:3b"},
            {"koboldcpp"},
            {"llama-3.1-8b-instant", "llama-3.3-70b-versatile"},
            {"meta-llama/llama-3.1-8b-instruct:free", "qwen/qwen-2.5-7b-instruct:free"},
            {"mistral-small-latest", "open-mistral-7b"},
            {"gemini-1.5-flash", "gemini-1.5-flash-8b"},
            {"gpt-4o-mini", "gpt-4.1-mini"}
    };
    // 1.0.10: база городов — только РФ (по просьбе сэра), по алфавиту; "" = без погоды.
    // Город можно и вписать любым через окно поиска (CitySearchScreen) — open-meteo понимает любой название.
    static final String[] CITIES = {
            "", "Астрахань", "Барнаул", "Белгород", "Брянск", "Владивосток", "Волгоград", "Воронеж",
            "Екатеринбург", "Иваново", "Ижевск", "Иркутск", "Казань", "Калининград", "Кемерово",
            "Киров", "Краснодар", "Красноярск", "Курск", "Липецк", "Магнитогорск", "Махачкала",
            "Москва", "Набережные Челны", "Нижневартовск", "Нижний Новгород", "Новокузнецк", "Новосибирск",
            "Норильск", "Омск", "Оренбург", "Пенза", "Пермь", "Петрозаводск", "Ростов-на-Дону", "Рязань",
            "Самара", "Санкт-Петербург", "Саратов", "Севастополь", "Симферополь", "Смоленск", "Сочи",
            "Ставрополь", "Сургут", "Тверь", "Тольятти", "Томск", "Тула", "Тюмень", "Уфа", "Ульяновск",
            "Хабаровск", "Чебоксары", "Челябинск", "Якутск", "Ярославль"
    };
    /** Точные русские имена областей — как в списке JarvisAlerts (держать синхронно). */
    private static final String[] REGIONS = {
            "", "Крым", "Севастополь", "Винницкая область", "Волынская область", "Днепропетровская область",
            "Донецкая область", "Житомирская область", "Закарпатская область", "Запорожская область",
            "Ивано-Франковская область", "Киевская область", "Кировоградская область", "Луганская область",
            "Львовская область", "Николаевская область", "Одесская область", "Полтавская область",
            "Ровенская область", "Сумская область", "Тернопольская область", "Харьковская область",
            "Херсонская область", "Хмельницкая область", "Черкасская область", "Черновицкая область",
            "Черниговская область", "Киев"
    };

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static JsonObject json; // кэш на время открытого меню

    /** 1.0.13: живой флаг «Голограмма в мире» — читает рендер-поток каждый кадр (без файла). */
    static volatile boolean holoFlag = true;

    /** Вкладка «Джарвис» существует только вместе с модом VertexJarvis. */
    static boolean available() {
        try {
            return FabricLoader.getInstance().isModLoaded("vertexjarvis");
        } catch (Throwable t) {
            return false;
        }
    }

    /** Прочитать файл заново (при открытии меню). Файла может не быть — тогда пустые значения. */
    static void reload() {
        try {
            Path p = file();
            json = p != null && Files.exists(p)
                    ? JsonParser.parseString(Files.readString(p, StandardCharsets.UTF_8)).getAsJsonObject()
                    : new JsonObject();
        } catch (Throwable t) {
            json = new JsonObject();
        }
        holoFlag = gb(R_HOLO, true);
    }

    // ---- чтение значений (с дефолтами, зеркалят JarvisConfig) ----

    private static boolean gb(int row, boolean def) {
        JsonElement e = json.get(IDS[row]);
        return e != null && e.isJsonPrimitive() ? e.getAsBoolean() : def;
    }

    private static int gi(int row, int def) {
        JsonElement e = json.get(IDS[row]);
        return e != null && e.isJsonPrimitive() ? e.getAsInt() : def;
    }

    private static double gd(int row, double def) {
        JsonElement e = json.get(IDS[row]);
        return e != null && e.isJsonPrimitive() ? e.getAsDouble() : def;
    }

    private static String gs(int row, String def) {
        JsonElement e = json.get(IDS[row]);
        return e != null && e.isJsonPrimitive() ? e.getAsString() : def;
    }

    /** Текст справа в строке меню. */
    static String valueText(int row) {
        switch (row) {
            case R_ENABLED:  return gb(row, true) ? "ВКЛ" : "ВЫКЛ";
            case R_ORB:      return gb(row, true) ? "ВКЛ" : "ВЫКЛ";
            case R_VOICE:    return gb(row, true) ? "ВКЛ" : "ВЫКЛ";
            case R_BRAIN:    return gb(row, true) ? "ВКЛ" : "ВЫКЛ";
            case R_PROVIDER: return gs(row, "ollama");
            case R_MODEL:    return gs(row, "qwen2.5:0.5b");
            case R_EVERY:    return gi(row, 120) + " с";
            case R_CPU:      return String.format(Locale.ROOT, "%.0f%%", gd(row, 0.90) * 100);
            case R_CITY: {
                String s = gs(row, "");
                return s.isEmpty() ? "—" : s;
            }
            case R_REGION: {
                String s = gs(row, "");
                return s.isEmpty() ? "—" : s.replace(" область", "");
            }
            case R_ALERTS:   return gb(row, true) ? "ВКЛ" : "ВЫКЛ";
            case R_PREDICT:  return gb(row, true) ? "ВКЛ" : "ВЫКЛ";
            case R_SAY:      return gi(row, 70) + "%";
            case R_NIGHT:    return String.format(Locale.ROOT, "×%.2f", gd(row, 1.0));
            case R_NEAR:     return String.format(Locale.ROOT, "×%.2f", gd(row, 1.0));
            case R_YELLOW:   return String.format(Locale.ROOT, "×%.2f", gd(row, 1.0));
            case R_SIREN:    return gb(row, true) ? "ВКЛ" : "ВЫКЛ";
            case R_HOLO:     return gb(row, true) ? "ВКЛ" : "ВЫКЛ";
            default:         return "";
        }
    }

    static String label(int row) {
        return LABELS[row];
    }

    /** Город из базы по индексу (для окна поиска). */
    static String city(int i) {
        return CITIES[i];
    }

    /** 1.0.10: выбрать город из окна поиска — сразу пишем файл, Джарвис подхватит вотчером. */
    static void setCity(String city) {
        try {
            json.addProperty("aiCity", city == null ? "" : city);
            save();
        } catch (Throwable ignored) {
        }
    }

    /**
     * 1.0.10: фильтр базы городов для окна поиска (без ""). Возвращает индексы CITIES.
     * Регистр не важен; допускаем опечатку ё/е. Аллокации допустимы — окно открыто только в меню.
     */
    static int[] filterCities(String q) {
        String s = q == null ? "" : q.trim().toLowerCase(Locale.ROOT).replace('ё', 'е');
        if (s.isEmpty()) {
            int[] all = new int[CITIES.length - 1];
            for (int i = 1; i < CITIES.length; i++) all[i - 1] = i;
            return all;
        }
        int[] tmp = new int[CITIES.length];
        int n = 0;
        for (int i = 1; i < CITIES.length; i++) {
            String c = CITIES[i].toLowerCase(Locale.ROOT).replace('ё', 'е');
            if (c.contains(s)) tmp[n++] = i;
        }
        int[] res = new int[n];
        System.arraycopy(tmp, 0, res, 0, n);
        return res;
    }

    /** Изменить значение: dir = +1 (Enter/ЛКМ) или −1 (кнопка −). Сразу сохраняет файл. */
    static void adjust(int row, int dir) {
        switch (KINDS[row]) {
            case K_BOOL:
                json.addProperty(IDS[row], !gb(row, true));
                break;
            case K_ENUM:
                cycleEnum(row, dir);
                break;
            case K_NUM: {
                double min = NUMS[row][0], max = NUMS[row][1], step = NUMS[row][2];
                double cur = NUMS[row][0] > 1 ? gi(row, (int) (row == R_EVERY ? 120 : 70)) : gd(row, row == R_CPU ? 0.90 : 1.0);
                double v = Math.max(min, Math.min(max, cur + dir * step));
                // чистим копейки от двойного сложения
                v = Math.round(v * 1000.0) / 1000.0;
                if (row == R_EVERY || row == R_SAY) json.addProperty(IDS[row], (int) v);
                else json.addProperty(IDS[row], v);
                break;
            }
            default:
                return;
        }
        save();
        if (row == R_HOLO) holoFlag = gb(R_HOLO, true); // живой флаг для рендера
    }

    private static void cycleEnum(int row, int dir) {
        String[] list;
        int cur;
        if (row == R_PROVIDER) {
            list = PROVIDERS;
            cur = indexOf(list, gs(row, "ollama"));
            int next = Math.floorMod(cur + dir, list.length);
            json.addProperty(IDS[row], list[next]);
            // смена провайдера — подставляем его первую модель (чтобы не остаться на несовместимой)
            json.addProperty("aiModel", MODELS[next][0]);
            return;
        } else if (row == R_MODEL) {
            int pi = indexOf(PROVIDERS, gs(R_PROVIDER, "ollama"));
            list = MODELS[pi];
            cur = indexOf(list, gs(row, MODELS[pi][0]));
            if (cur < 0) cur = 0; // модель не из списка — начинаем с первой
        } else if (row == R_CITY) {
            list = CITIES;
            cur = indexOf(list, gs(row, ""));
        } else { // R_REGION
            list = REGIONS;
            cur = indexOf(list, gs(row, ""));
        }
        int next = Math.floorMod(cur + dir, list.length);
        json.addProperty(IDS[row], list[next]);
    }

    private static int indexOf(String[] a, String s) {
        for (int i = 0; i < a.length; i++) if (a[i].equals(s)) return i;
        return 0;
    }

    private static void save() {
        try {
            Path p = file();
            if (p != null) Files.writeString(p, GSON.toJson(json), StandardCharsets.UTF_8);
        } catch (Throwable ignored) {
        }
    }

    private static Path file() {
        try {
            return FabricLoader.getInstance().getGameDir().resolve("vertex-jarvis.json");
        } catch (Throwable t) {
            return null;
        }
    }
}
