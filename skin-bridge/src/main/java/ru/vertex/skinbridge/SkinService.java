package ru.vertex.skinbridge;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.AbstractClientPlayerEntity;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.NativeImageBackedTexture;
import net.minecraft.client.util.DefaultSkinHelper;
import net.minecraft.client.util.SkinTextures;
import net.minecraft.util.Identifier;

import java.io.ByteArrayInputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.lang.reflect.RecordComponent;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Инектор скинов для ЧУЖИХ игроков.
 *
 * Вся цепочка провайдеров живёт на сервере скинов VerteX (Express):
 *   GET {skinServer}/skin/<ник> → PNG + заголовок X-Vertex-Skin-Model (classic|slim)
 * Сервер сам по порядку пробует: свою базу (игроки VerteX) → Mojang → внешние
 * хостинги (ely.by, mc-heads, minotar). Мод ходит только на наш сервер.
 *
 * Версионная устойчивость: НЕ используем authlib (GameProfile — его API меняется
 * между версиями MC, что валило игру NoSuchMethodError на 1.21.11). Ник — через
 * Entity#getName(). Проверка «это дефолтный Стив» — сравнением с DefaultSkinHelper.
 * Новый SkinTextures собираем рефлексией по структуре record'а, т.к. набор
 * компонентов меняется между версиями. Любая ошибка — тихо пропускаем игрока
 * (остаётся Стив), НИКОГДА не роняем игру.
 */
public final class SkinService {
    private static final long NEGATIVE_TTL_MS = 10 * 60 * 1000L; // после неудачи не дёргаем сервер 10 минут
    private static final Gson GSON = new Gson();
    private static final ExecutorService EXEC = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "vertex-skin-fetcher");
        t.setDaemon(true);
        return t;
    });
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    private static volatile String serverBase;
    private static final Map<String, SkinTextures> resolved = new ConcurrentHashMap<>();
    private static final Map<String, Long> failed = new ConcurrentHashMap<>();
    private static final Set<String> pending = ConcurrentHashMap.newKeySet();
    private static final Set<String> diagLogged = ConcurrentHashMap.newKeySet();
    private static boolean configLoaded;

    private SkinService() { }

    /** Разовый диагностический лог на пару (игрок, причина) — видно, где именно стопорится цепочка. */
    private static void diag(String name, String reason) {
        if (diagLogged.add(name + "|" + reason)) {
            VertexSkinBridgeClient.LOGGER.info("[VertexSkinBridge] инектор: {} — {}", name, reason);
        }
    }

    /** Разовый лог ошибки из mixin (не спамим на каждый кадр). */
    public static void logMixinError(Throwable t) {
        if (diagLogged.add("mixin|" + t.getClass().getName() + "|" + t.getMessage())) {
            VertexSkinBridgeClient.LOGGER.warn("[VertexSkinBridge] ошибка в mixin (однократно): {}", t.toString());
        }
    }

    private static void loadConfig() {
        if (configLoaded) return;
        synchronized (SkinService.class) {
            if (configLoaded) return;
            try {
                Path cfg = FabricLoader.getInstance().getGameDir()
                        .resolve("vertex-skin").resolve("config.json");
                if (Files.isRegularFile(cfg)) {
                    JsonObject o = GSON.fromJson(Files.readString(cfg, StandardCharsets.UTF_8), JsonObject.class);
                    if (o != null && o.has("skinServer")) {
                        String base = o.get("skinServer").getAsString().trim();
                        while (base.endsWith("/")) base = base.substring(0, base.length() - 1);
                        serverBase = base.isEmpty() ? null : base;
                    }
                }
            } catch (Exception e) {
                VertexSkinBridgeClient.LOGGER.warn("[VertexSkinBridge] config.json не прочитан: {}", e.toString());
            }
            configLoaded = true;
        }
        if (serverBase != null) {
            VertexSkinBridgeClient.LOGGER.info("[VertexSkinBridge] сервер скинов: {}", serverBase);
        }
    }

    /**
     * Вызывается из mixin на render-потоке для каждого игрока.
     * @param current то, что ванила собралась вернуть (дефолтный Стив для оффлайн-профилей).
     * @return новые SkinTextures, если для игрока уже скачан скин; иначе null (оставляем как есть).
     */
    public static SkinTextures resolve(AbstractClientPlayerEntity player, SkinTextures current) {
        try {
            if (player == null) return null;
            if (current == null) { diag("resolve", "ваниль не вернула текущие текстуры (current=null)"); return null; }
            if (player == MinecraftClient.getInstance().player) return null; // свой игрок — через local.png
            String name = player.getName().getString(); // Entity#getName, authlib не трогаем
            if (name == null || name.isEmpty() || name.length() > 16) {
                diag("?", "имя игрока не распознано");
                return null;
            }
            // Трогаем только дефолтных Стивов: если сервер/ванилия уже дали настоящий скин — не мешаем.
            if (!isDefaultSkin(player.getUuid(), current)) {
                diag(name, "у игрока уже есть свой скин (не Стив) — не вмешиваюсь");
                return null;
            }
            loadConfig();
            if (serverBase == null) {
                diag(name, "сервер скинов не задан (нет vertex-skin/config.json)");
                return null;
            }
            diag(name, "это дефолтный Стив — запрашиваю сервер скинов " + serverBase);

            SkinTextures ready = resolved.get(name);
            if (ready != null) return ready;
            Long f = failed.get(name);
            if (f != null && System.currentTimeMillis() - f < NEGATIVE_TTL_MS) return null;
            if (pending.add(name)) {
                EXEC.execute(() -> fetch(name, current));
            }
            return null;
        } catch (Throwable t) {
            // Несовместимость версии и т.п. — игрок остаётся Стивом, но игра НЕ падает.
            return null;
        }
    }

    /**
     * Дефолтный ли это скин (Steve/Alex из DefaultSkinHelper) — значит сервер не прислал текстуры.
     * ПОЛНОСТЬЮ без прямых вызовов методов Minecraft: record-аксессоры и статический метод
     * DefaultSkinHelper ищем рефлексией (на 1.21.11 прямые вызовы texture() падали NoSuchMethodError
     * — intermediary-имена компонентов сменились, а молчаливый catch превращал это в «у игрока свой скин»).
     * Сравниваем только «значимые» компоненты record'а (Identifier/String/enum) — Predicate-компоненты
     * равны только по ссылке, их сравнивать нельзя.
     */
    private static boolean isDefaultSkin(UUID uuid, SkinTextures current) throws Throwable {
        try {
            SkinTextures def = defaultSkinTextures(uuid);
            if (def == null) return true; // DefaultSkinHelper не распознан — лучше попробовать достать скин (кэшируется), чем молча оставить Стива
            RecordComponent[] comps = SkinTextures.class.getRecordComponents();
            if (comps == null) return true;
            for (RecordComponent rc : comps) {
                Class<?> t = rc.getType();
                if (t != Identifier.class && !t.isEnum() && t != String.class) continue;
                Object a = rc.getAccessor().invoke(def);
                Object b = rc.getAccessor().invoke(current);
                if (!Objects.equals(a, b)) return false;
            }
            return true;
        } catch (Throwable t) {
            diag("isDefaultSkin", "не смог сравнить с дефолтом: " + t + " — всё равно пробую сервер скинов");
            return true;
        }
    }

    /** DefaultSkinHelper.getSkinTextures(UUID) через рефлексию — без привязки к intermediary-имени метода. */
    private static SkinTextures defaultSkinTextures(UUID uuid) throws Exception {
        for (Method m : DefaultSkinHelper.class.getMethods()) {
            Class<?>[] p = m.getParameterTypes();
            if (p.length == 1 && p[0] == UUID.class && SkinTextures.class.isAssignableFrom(m.getReturnType())) {
                m.setAccessible(true);
                return (SkinTextures) m.invoke(null, uuid);
            }
        }
        return null;
    }

    /** Фоновый поток: качает PNG через наш сервер; текстуру регистрируем на render-потоке. */
    private static void fetch(String name, SkinTextures template) {
        try {
            String url = serverBase + "/skin/" + URLEncoder.encode(name, StandardCharsets.UTF_8);
            HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(8))
                    .header("Accept", "image/png")
                    .GET()
                    .build();
            HttpResponse<byte[]> resp = HTTP.send(req, HttpResponse.BodyHandlers.ofByteArray());
            if (resp.statusCode() != 200) {
                failed.put(name, System.currentTimeMillis());
                if (resp.statusCode() != 404) {
                    VertexSkinBridgeClient.LOGGER.warn("[VertexSkinBridge] сервер скинов: HTTP {} для {}", resp.statusCode(), name);
                }
                return;
            }
            byte[] body = resp.body();
            if (body == null || body.length < 70) {
                failed.put(name, System.currentTimeMillis());
                return;
            }
            String modelHeader = resp.headers().firstValue("X-Vertex-Skin-Model").orElse("classic");
            NativeImage image = NativeImage.read(new ByteArrayInputStream(body));
            MinecraftClient.getInstance().execute(() -> apply(name, template, image, modelHeader));
        } catch (Throwable t) {
            failed.put(name, System.currentTimeMillis());
            VertexSkinBridgeClient.LOGGER.warn("[VertexSkinBridge] скин для {} не скачан: {}", name, t.toString());
        }
    }

    /**
     * Версионно-устойчивое создание текстуры из NativeImage. Прямой вызов
     * new NativeImageBackedTexture(image) на новых версиях (1.21.11) падает
     * NoSuchMethodError 'void net.minecraft.class_1043.<init>(net.minecraft.class_1011)' —
     * конструктор сменил сигнатуру. Ищем подходящий конструктор рефлексией.
     */
    private static Object createTexture(NativeImage image) {
        Class<?> clazz = NativeImageBackedTexture.class;
        // 1) конструктор с одним параметром, принимающим NativeImage.
        for (Constructor<?> c : clazz.getDeclaredConstructors()) {
            Class<?>[] p = c.getParameterTypes();
            if (p.length == 1 && p[0].isAssignableFrom(image.getClass())) {
                try {
                    c.setAccessible(true);
                    Object tex = c.newInstance(image);
                    safeUpload(tex);
                    return tex;
                } catch (Throwable ignored) {}
            }
        }
        // 1b) конструктор (Supplier, NativeImage) — так стало с 1.21.11 (проверено по байткоду:
        //     ctors: (Supplier,NativeImage), (String,int,int,boolean), (Supplier,int,int,boolean)).
        for (Constructor<?> c : clazz.getDeclaredConstructors()) {
            Class<?>[] p = c.getParameterTypes();
            if (p.length == 2 && p[0] == java.util.function.Supplier.class && p[1].isAssignableFrom(image.getClass())) {
                try {
                    c.setAccessible(true);
                    Object tex = c.newInstance((java.util.function.Supplier<NativeImage>) () -> image, image);
                    safeUpload(tex);
                    return tex;
                } catch (Throwable ignored) {}
            }
        }
        // 2) конструктор (NativeImage, boolean) — появляется в новых версиях.
        for (Constructor<?> c : clazz.getDeclaredConstructors()) {
            Class<?>[] p = c.getParameterTypes();
            if (p.length == 2 && p[0].isAssignableFrom(image.getClass()) && p[1] == boolean.class) {
                try {
                    c.setAccessible(true);
                    try { return c.newInstance(image, Boolean.FALSE); } catch (Throwable e1) {
                        return c.newInstance(image, Boolean.TRUE);
                    }
                } catch (Throwable ignored) {}
            }
        }
        // 3) конструктор без аргументов + метод с одним параметром NativeImage (setImage/upload).
        for (Constructor<?> c : clazz.getDeclaredConstructors()) {
            if (c.getParameterTypes().length != 0) continue;
            try {
                c.setAccessible(true);
                Object tex = c.newInstance();
                for (Method m : clazz.getMethods()) {
                    Class<?>[] mp = m.getParameterTypes();
                    if (mp.length == 1 && mp[0].isAssignableFrom(image.getClass())) {
                        m.setAccessible(true);
                        m.invoke(tex, image);
                        safeUpload(tex);
                        return tex;
                    }
                }
            } catch (Throwable ignored) {}
        }
        return null;
    }

    /** Повторная заливка пикселей на GPU (upload стабилен между 1.21.1 и 1.21.11); безвредна при повторе. */
    private static void safeUpload(Object tex) {
        try { ((NativeImageBackedTexture) tex).upload(); } catch (Throwable ignored) {}
    }

    /** Identifier «vertexskinbridge:dynamic» без привязки к версии: статическая фабрика (String,String) или ctor. */
    private static Identifier createIdentifier() {
        try {
            for (Method m : Identifier.class.getDeclaredMethods()) {
                Class<?>[] p = m.getParameterTypes();
                if (Modifier.isStatic(m.getModifiers()) && p.length == 2
                        && p[0] == String.class && p[1] == String.class
                        && m.getReturnType() == Identifier.class) {
                    m.setAccessible(true);
                    return (Identifier) m.invoke(null, "vertexskinbridge", "dynamic");
                }
            }
            for (Constructor<?> c : Identifier.class.getDeclaredConstructors()) {
                Class<?>[] p = c.getParameterTypes();
                if (p.length == 2 && p[0] == String.class && p[1] == String.class) {
                    c.setAccessible(true);
                    return (Identifier) c.newInstance("vertexskinbridge", "dynamic");
                }
            }
        } catch (Throwable ignored) {}
        return null;
    }

    /**
     * Регистрация динамической текстуры. До 1.21.10 — registerDynamicTexture(String, текстура) -> Identifier.
     * С 1.21.11 (проверено по байткоду клиента) registerDynamicTexture удалён: остался только
     * registerTexture(Identifier, текстура) -> void, но у TextureManager рядом есть closeTexture(Identifier, текстура)
     * с ТОЙ ЖЕ сигнатурой — его вызов закрыл бы GL-текстуру. Поэтому каждый кандидат проверяем:
     * после вызова getTexture(id) должен вернуть именно нашу текстуру; если нет — пересоздаём текстуру
     * (старая могла быть закрыта) и пробуем следующего кандидата.
     */
    private static Identifier registerDynamic(Object texture, NativeImage image) {
        Object tm = MinecraftClient.getInstance().getTextureManager();
        Class<?> texClass = texture.getClass();
        // 1) registerDynamicTexture(String, текстура) -> Identifier (до 1.21.10 включительно)
        try {
            for (Method m : tm.getClass().getMethods()) {
                Class<?>[] p = m.getParameterTypes();
                if (p.length == 2 && p[0] == String.class && p[1].isAssignableFrom(texClass)
                        && m.getReturnType() == Identifier.class) {
                    m.setAccessible(true);
                    return (Identifier) m.invoke(tm, "vertexskinbridge", texture);
                }
            }
        } catch (Throwable t) {
            VertexSkinBridgeClient.LOGGER.warn("[VertexSkinBridge] registerDynamicTexture не удался: {}", t.toString());
        }
        // 2) registerTexture(Identifier, текстура) -> void (1.21.11+)
        try {
            Identifier vid = createIdentifier();
            if (vid == null) return null;
            Method getTexture = null;
            for (Method m : tm.getClass().getMethods()) {
                Class<?>[] p = m.getParameterTypes();
                if (p.length == 1 && p[0] == Identifier.class
                        && m.getReturnType().isAssignableFrom(texClass)) {
                    getTexture = m;
                    break;
                }
            }
            Object tex = texture;
            for (Method m : tm.getClass().getMethods()) {
                Class<?>[] p = m.getParameterTypes();
                if (p.length == 2 && p[0] == Identifier.class && p[1].isAssignableFrom(tex.getClass())
                        && m.getReturnType() == void.class) {
                    try {
                        m.setAccessible(true);
                        m.invoke(tm, vid, tex);
                        if (getTexture != null && getTexture.invoke(tm, vid) == tex) {
                            return vid;
                        }
                        // не тот метод — текстура могла быть закрыта, создаём заново
                        tex = createTexture(image);
                        if (tex == null) return null;
                    } catch (Throwable ignored) {}
                }
            }
        } catch (Throwable t) {
            VertexSkinBridgeClient.LOGGER.warn("[VertexSkinBridge] registerTexture не удался: {}", t.toString());
        }
        return null;
    }

    /** Только render-поток: GL-текстуры нельзя создавать из фоновых потоков. */
    private static void apply(String name, SkinTextures template, NativeImage image, String modelHeader) {
        try {
            Object texture = createTexture(image);
            if (texture == null) {
                failed.put(name, System.currentTimeMillis());
                VertexSkinBridgeClient.LOGGER.warn("[VertexSkinBridge] скин {} не применён: не нашёл подходящий конструктор текстуры в этой версии MC", name);
                return;
            }
            Identifier id = registerDynamic(texture, image);
            if (id == null) {
                failed.put(name, System.currentTimeMillis());
                VertexSkinBridgeClient.LOGGER.warn("[VertexSkinBridge] скин {} не применён: не нашёл registerDynamicTexture/registerTexture в этой версии MC", name);
                return;
            }
            boolean slim = "slim".equalsIgnoreCase(modelHeader);
            SkinTextures patched = withTextureAndModel(template, id, slim);
            if (patched == null) {
                failed.put(name, System.currentTimeMillis());
                VertexSkinBridgeClient.LOGGER.warn("[VertexSkinBridge] не смог собрать SkinTextures для {} (форма record'а не узнаана)", name);
                return;
            }
            resolved.put(name, patched);
            VertexSkinBridgeClient.LOGGER.info("[VertexSkinBridge] скин {} применён ({}).", name, slim ? "slim" : "classic");
        } catch (Throwable t) {
            failed.put(name, System.currentTimeMillis());
            VertexSkinBridgeClient.LOGGER.warn("[VertexSkinBridge] скин {} не применён: {}", name, t.toString());
        } finally {
            pending.remove(name);
        }
    }

    /**
     * Копия record'а SkinTextures с заменённой текстурой и моделью, без привязки
     * к конкретному набору компонентов (он меняется между версиями MC).
     *
     * Проверено по байткоду клиентов:
     *  - 1.21.1: record(Identifier texture, String url, Identifier cape, Identifier elytra, enum Model, boolean);
     *  - 1.21.11: record(AssetInfo.TextureAsset skin, TextureAsset cape, TextureAsset elytra,
     *                    enum PlayerSkinType, boolean) — Identifier и enum Model внутрь record'а больше не входят,
     *                    текстура живёт внутри интерфейса TextureAsset (геттер () -> Identifier).
     * Стратегии: Identifier-компонент — меняем первый ненулевой (текстура всегда первый);
     * интерфейс-ассет — отдаём Proxy, отвечающий нашим Identifier'ом на любой геттер Identifier;
     * конкретный класс-ассет — пересобираем конструктором с перебором аргументов и проверкой результата.
     */
    private static SkinTextures withTextureAndModel(SkinTextures template, Identifier texId, boolean slim) {
        try {
            RecordComponent[] comps = SkinTextures.class.getRecordComponents();
            if (comps == null) return null;
            Class<?>[] types = new Class<?>[comps.length];
            Object[] args = new Object[comps.length];
            boolean textureReplaced = false;
            for (int i = 0; i < comps.length; i++) {
                types[i] = comps[i].getType();
                Object v = comps[i].getAccessor().invoke(template);
                if (!textureReplaced && v != null) {
                    if (types[i] == Identifier.class) {
                        // 1.21.1: текстура скина — первый Identifier-компонент record'а.
                        args[i] = texId;
                        textureReplaced = true;
                        continue;
                    }
                    Object replaced = replaceTextureIn(v, texId);
                    if (replaced != null) {
                        args[i] = replaced;
                        textureReplaced = true;
                        continue;
                    }
                }
                args[i] = v;
            }
            if (!textureReplaced) return null;
            // Модель: при slim ищем SLIM-константу (по String-метаданным — в проде имена констант
            // обфусцированы); при classic оставляем ванильную модель как есть.
            if (slim) {
                boolean modelFound = false;
                for (int i = 0; i < comps.length; i++) {
                    if (types[i].isEnum()) {
                        Object m = pickModel(types[i], true);
                        if (m != null) args[i] = m;
                        modelFound = true;
                        break;
                    }
                }
                if (!modelFound) return null;
            }
            Constructor<?> ctor = SkinTextures.class.getDeclaredConstructor(types);
            ctor.setAccessible(true);
            return (SkinTextures) ctor.newInstance(args);
        } catch (Throwable t) {
            return null;
        }
    }

    /** Копия объекта-ассета с заменённым Identifier текстуры, либо null. */
    private static Object replaceTextureIn(Object asset, Identifier texId) {
        try {
            Class<?> t = asset.getClass();
            // 1.21.11+: значение компонента реализует интерфейс с геттером () -> Identifier (TextureAsset) —
            // подсовываем Proxy, который на любой такой геттер отвечает нашей текстурой.
            Class<?> ifc = t.isInterface() && hasIdentifierGetter(t) ? t : null;
            if (ifc == null) {
                for (Class<?> i : t.getInterfaces()) {
                    if (hasIdentifierGetter(i)) { ifc = i; break; }
                }
            }
            if (ifc != null) {
                final Object old = asset;
                return Proxy.newProxyInstance(SkinService.class.getClassLoader(), new Class<?>[]{ifc},
                        (p, m, a) -> {
                            if (m.getDeclaringClass() != Object.class
                                    && m.getReturnType() == Identifier.class && m.getParameterCount() == 0) {
                                return texId;
                            }
                            try {
                                return m.invoke(old, a);
                            } catch (InvocationTargetException e) {
                                throw e.getCause();
                            }
                        });
            }
            return rebuildByCtor(asset, texId);
        } catch (Throwable e) {
            return null;
        }
    }

    private static boolean hasIdentifierGetter(Class<?> c) {
        for (Method m : c.getMethods()) {
            if (m.getParameterCount() == 0 && m.getReturnType() == Identifier.class) return true;
        }
        return false;
    }

    /** Пересборка конкретного класса-ассета конструктором: перебор аргументов с проверкой геттера текстуры. */
    private static Object rebuildByCtor(Object asset, Identifier texId) {
        try {
            Class<?> k = asset.getClass();
            if (k.isInterface()) return null;
            List<Method> getters = new ArrayList<>();
            for (Method m : k.getMethods()) {
                if (m.getParameterCount() == 0 && !Modifier.isStatic(m.getModifiers())
                        && m.getDeclaringClass() != Object.class) {
                    getters.add(m);
                }
            }
            List<Object> pool = new ArrayList<>(getters.size() + 1);
            for (Method g : getters) {
                try { pool.add(g.invoke(asset)); } catch (Throwable ignored) {}
            }
            pool.add(texId);
            for (Constructor<?> c : k.getDeclaredConstructors()) {
                Class<?>[] p = c.getParameterTypes();
                if (p.length == 0 || p.length > 4) continue;
                int total = 1;
                for (int i = 0; i < p.length; i++) total *= pool.size();
                if (total > 4096) continue;
                c.setAccessible(true);
                for (int mask = 0; mask < total; mask++) {
                    int m2 = mask;
                    Object[] args = new Object[p.length];
                    boolean usesNew = false, ok = true;
                    for (int i = 0; i < p.length; i++) {
                        Object v = pool.get(m2 % pool.size());
                        m2 /= pool.size();
                        if (v == texId) usesNew = true;
                        if (v != null && !p[i].isInstance(v)) { ok = false; break; }
                        args[i] = v;
                    }
                    if (!ok || !usesNew) continue;
                    try {
                        Object built = c.newInstance(args);
                        for (Method g : getters) {
                            if (g.getReturnType() != Identifier.class) continue;
                            try {
                                if (texId.equals(g.invoke(built)) && !texId.equals(g.invoke(asset))) return built;
                            } catch (Throwable ignored) {}
                        }
                    } catch (Throwable ignored) {}
                }
            }
        } catch (Throwable ignored) {}
        return null;
    }

    /**
     * Константа enum'а модели: SLIM при slim, иначе WIDE/CLASSIC. В проде имена констант обфусцированы,
     * поэтому сначала ищем по String-полю константы («slim»/«wide»/«classic»), потом по имени (dev).
     */
    private static Object pickModel(Class<?> enumClass, boolean slim) {
        Object[] constants = enumClass.getEnumConstants();
        if (constants == null || constants.length == 0) return null;
        for (Field f : enumClass.getDeclaredFields()) {
            if (f.getType() != String.class || Modifier.isStatic(f.getModifiers())) continue;
            f.setAccessible(true);
            for (Object c : constants) {
                try {
                    String s = (String) f.get(c);
                    if (s == null) continue;
                    String l = s.toLowerCase(Locale.ROOT);
                    if (slim && l.equals("slim")) return c;
                    if (!slim && (l.equals("wide") || l.equals("classic") || l.equals("normal"))) return c;
                } catch (Throwable ignored) {}
            }
        }
        for (Object c : constants) {
            String n = ((Enum<?>) c).name().toLowerCase(Locale.ROOT);
            if (slim && n.equals("slim")) return c;
            if (!slim && (n.equals("wide") || n.equals("classic"))) return c;
        }
        return null;
    }
}