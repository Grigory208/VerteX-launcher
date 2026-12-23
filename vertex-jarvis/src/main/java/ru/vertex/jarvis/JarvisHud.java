package ru.vertex.jarvis;

import net.minecraft.block.MapColor;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.entity.TntEntity;
import net.minecraft.entity.mob.HostileEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import org.lwjgl.glfw.GLFW;

import java.util.List;

/**
 * Шар-компаньон Джарвиса: циан-энергия (реактор), орбитальные точки, «глаз» смотрит на курсор.
 *
 * Оптимизация: вся геометрия круга предрассчитана один раз (статические массивы),
 * рендер — только fill() (плоские квады, GPU-дешёвые), ноль аллокаций в кадре.
 * Логика не чаще одного раза в 100 мс, реплики не чаще 5 с.
 *
 * Озвучка: ванильный диктор (NarratorManager.narrate(String) = method_19788 —
 * идентичен в 1.21.1 и 1.21.11) + дублирующее сообщение в чат (ChatHud.addMessage
 * = method_1812 — идентичен). Русский TTS берётся из системного голоса Windows.
 *
 * Управление (GLFW-опрос, версия-иммунно):
 *   J        — доклад (здоровье, голод, координаты, FPS);
 *   Shift+J  — переключение выживание ↔ креатив (sendChatCommand method_45730 — идентичен);
 *   Ctrl+J   — показать/скрыть шар (голос остаётся);
 *   бой (hurtTime > 0) — шар прячется на 3.5 с, чтобы не мешать в PvP;
 *   TNT рядом — голосовое предупреждение.
 *
 * Позиция: у ЛЕВОГО ПЛЕЧА игрока (yaw-относительно) — не пересекает прицел;
 * детализация — дуговой реактор: вращающиеся катушки, кольца, диск, белое ядро.
 *
 * МОЗГ 0.4.0 (клиентский «моб»: сервер ни о чём не знает):
 *   разведка раз в 5 с — игроки/враждебные мобы в Box 24×12×24 (getEntitiesByClass
 *   method_8390, владелец class_1924 EntityView, вызов через class_638 = HIER),
 *   тип поверхности — getMapColor method_26205 (владелец class_4970$class_4971, вызов
 *   через class_2680 = HIER) + константы MapColor class_3620 (идентичны в обеих);
 *   >=2 врагов или >=2 чужих игроков → holdMode: шар отступает на 6 блоков за спину,
 *   реактор краснеет; тишина 8 с → возвращается к плечу;
 *   голос игрока — VoiceMonitor (javax.sound.sampled, RMS): реактор оживает,
 *   катушки ускоряются, после паузы — «Слушаю вас,».
 *
 * МЫШЛЕНИЕ 0.5.0 (память + приоритеты + советы):
 *   думает каждые 2 с — оценивает ситуацию по важности (здоровье → голод →
 *   ночь + мобы → окружение → толпа) и сам решает, что сказать (не чаще раза
 *   в 60 с, критичное — в 15–20 с); isNight method_23886 (class_1937, идентичен);
 *   память сессии: считает стычки (hurtTime field_6235, уже верифицирован),
 *   помнит последнюю угрозу — доклад J включает итоги.
 *
 * ИИ-МОЗГ 0.7.0 (как у модов Jarvis AI butler / ai-companion):
 *   два пути: локальный Ollama (qwen2.5:0.5b на 127.0.0.1:11434) ИЛИ облачный
 *   провайдер (groq/openrouter/mistral/gemini/openai — все OpenAI-совместимые,
 *   ключ в vertex-jarvis.json). Джарвис отправляет собранную им самим обстановку
 *   (здоровье, ночь, мобы, поверхность, память) и озвучивает ответ модели;
 *   критичные реплики (здоровье, голод) всегда мгновенные по правилам — не ждут
 *   модель. Нет ни Ollama, ни ключа — честно работают правила. Вся сеть в
 *   daemon-потоке, в кадре ноль затрат.
 */
public final class JarvisHud {
    private JarvisHud() {}

    /** Диаметр шара в блоках (настоящий размер в мире). */
    private static final double ORB_DIAM = 0.55;

    // ===== состояние =====
    private static long window = 0;
    private static double mouseX, mouseY, mouseScale = 1;
    /** Мировая позиция шара (инерционная, lerp 0.15/кадр). NaN = ещё не инициализирована. */
    private static double orbWX = Double.NaN, orbWY, orbWZ;
    private static long t = 0;

    // ввод
    private static boolean prevJ = false;
    private static boolean greeted = false;
    private static long lastLogic = 0, lastSay = 0, lastTntCheck = 0;
    private static boolean tntNear = false;
    /** До какого времени прятать шар (бой: hurtTime > 0 → +3.5 с), чтобы не мешал в PvP. */
    private static long combatUntil = 0;

    // ===== мозг 0.4.0: разведка + голос =====
    private static long lastScan = 0;
    private static int playersNear, hostilesNear;
    /** Истина, когда рядом угроза (>=2 врагов или >=2 чужих игроков): шар отступает за спину. */
    private static boolean holdMode = false;
    private static long safeSince = 0;
    private static String terrain = null;
    private static long lastTerrainSay = 0;
    private static boolean prevSpeaking = false;
    private static long lastVoiceGreet = 0, speechStartedAt = 0;

    // ===== мышление 0.5.0: память + приоритеты =====
    private static int damageCount = 0;      // стычек за сессию (память эпизодов)
    private static boolean prevHurt = false;
    private static long lastThink = 0;
    /** Не чаще одного «размышления» в 60 с (критичное — чаще, см. cd в think()). */
    private static long lastThoughtSay = 0;
    /** Когда в последний раз была угроза (память: «недавно был бой»). */
    private static long lastDangerAt = 0;

    public static void onHud(DrawContext ctx, MinecraftClient mc) {
        if (!JarvisMod.CONFIG.enabled || mc.player == null) return;
        try {
            window = mc.getWindow().getHandle();
            long now = System.currentTimeMillis();
            t = now;
            if (mc.player.hurtTime > 0) combatUntil = now + 3500; // получил урон — шар прячется на 3.5 с
            boolean hurt = mc.player.hurtTime > 0;
            if (hurt && !prevHurt) { damageCount++; lastDangerAt = now; } // память: ещё одна стычка
            prevHurt = hurt;
            updateMouse(mc);
            handleKeys(mc);
            logic(mc, now);
            draw(ctx, mc);
        } catch (Throwable ignored) {
            // Джарвис никогда не роняет игру
        }
    }

    // ================= логика =================
    private static void logic(MinecraftClient mc, long now) {
        if (now - lastLogic < 100) return;
        lastLogic = now;

        // приветствие раз за сессию
        if (!greeted) {
            greeted = true;
            speak(mc, pick(
                    "Готов к работе, сэр. J — доклад, Шифт+J — режим, Контрол+Шифт+J — снимок, /джарвис — вопрос.",
                    "Джарвис на связи, сэр. Справка: J — доклад, Шифт+J — режим, Контрол+Шифт+J — снимок, /джарвис — вопрос.",
                    "Все системы в норме, сэр. J — доклад, Шифт+J — режим, Контрол+Шифт+J — снимок, /джарвис — вопрос."));
        }

        VoiceMonitor.start(); // микрофон (чистая Java; при недоступности — строка в лог, остальное работает)

        // ИИ-мозг: зонд связи с Ollama (свой троттл) + готовые ответы из daemon-потока
        if (JarvisMod.CONFIG.aiEnabled == Boolean.TRUE) {
            JarvisAI.ensureProbed(JarvisMod.CONFIG.aiProvider, JarvisMod.CONFIG.aiUrl, JarvisMod.CONFIG.aiKey);
            String ai = JarvisAI.pollReply();
            if (ai != null) {
                lastThoughtSay = now;
                speak(mc, ai);
            }
        }

        // 0.10.0 «руки»: результат скриншота из daemon-потока (Robot)
        String shot = JarvisHands.pollShot();
        if (shot != null) speak(mc, shot);

        // 0.12.5: тревоги UA — one-shot события (объявление/отбой в моей области)
        String ev = JarvisAlerts.pollEvent();
        if (ev != null) speak(mc, ev);

        // разведка мира, реакция на голос и «мышление» — свои троттлы внутри
        scanWorld(mc, now);
        watchVoice(mc, now);
        think(mc, now);

        // TNT-тревога: не чаще раза в 2 с, только при угрозе
        if (now - lastTntCheck > 2000) {
            lastTntCheck = now;
            try {
                double px = mc.player.getX(), py = mc.player.getY(), pz = mc.player.getZ();
                Box box = new Box(px - 16, py - 16, pz - 16, px + 16, py + 16, pz + 16);
                List<TntEntity> tnts = mc.world.getEntitiesByClass(TntEntity.class, box, e -> true);
                boolean danger = tnts != null && !tnts.isEmpty();
                if (danger && !tntNear && now - lastSay > 5000) {
                    TntEntity closest = tnts.get(0);
                    double best = mc.player.distanceTo(closest);
                    for (TntEntity e : tnts) {
                        double d = mc.player.distanceTo(e);
                        if (d < best) { best = d; closest = e; }
                    }
                    int sec = Math.max(0, (int) Math.ceil(closest.getFuse() / 20f));
                    speak(mc, pick("Сэр, рядом заряд! Детонация через ", "Сэр, обнаружена взрывчатка! До взрыва ",
                            "ТНТ, сэр! Стремно — уходить надо — ") + sec + " " + plural(sec) + "!");
                }
                tntNear = danger;
            } catch (Throwable ignored) {
            }
        }
    }

    // ================= мозг 0.4.0: разведка мира =================
    /**
     * Джарвис «смотрит» на мир буквально: раз в 5 с сканирует Box 24×12×24 вокруг игрока —
     * чужие игроки (PlayerEntity class_1657), враждебные мобы (HostileEntity class_1588),
     * тип поверхности под ногами (MapColor class_3620). Решает, безопасно ли лететь рядом:
     * толпа/враги → отступает за спину и краснеет; тишина 8 с → возвращается к плечу.
     * getEntitiesByClass method_8390 (владелец class_1924 EntityView, вызов через class_638 = HIER),
     * isAlive method_5805 (class_1297), getMapColor method_26205 (владелец class_4970$class_4971,
     * вызов через class_2680 = HIER) — идентичны в 1.21.1 и 1.21.11.
     */
    private static void scanWorld(MinecraftClient mc, long now) {
        try {
            if (now - lastScan < 5000) return;
            lastScan = now;
            double px = mc.player.getX(), py = mc.player.getY(), pz = mc.player.getZ();
            Box box = new Box(px - 12, py - 6, pz - 12, px + 12, py + 6, pz + 12);
            List<PlayerEntity> ps = mc.world.getEntitiesByClass(PlayerEntity.class, box,
                    p -> p != null && p != mc.player && p.isAlive());
            List<HostileEntity> hs = mc.world.getEntitiesByClass(HostileEntity.class, box,
                    h -> h != null && h.isAlive());
            playersNear = ps == null ? 0 : ps.size();
            hostilesNear = hs == null ? 0 : hs.size();
            boolean danger = hostilesNear >= 2 || playersNear >= 2; // «арена»: толпа или враги рядом
            if (danger) lastDangerAt = now;                         // память: угроза прямо сейчас
            if (danger && !holdMode) {
                holdMode = true;
                safeSince = 0;
                if (now - lastSay > 4000)
                    speak(mc, pick("Сэр, фиксирую угрозу: рядом ", "Сэр, к нам сближаются: ", "Внимание, сэр, рядом ")
                            + (hostilesNear + playersNear)
                            + pick(" враждебных/игроков. Держусь позади вас.", " — занимаю позицию позади вас.", " целей. Крипова! Прикрываю со спины."));
            } else if (!danger && holdMode) {
                if (safeSince == 0) safeSince = now;
                else if (now - safeSince > 8000) {
                    holdMode = false;
                    safeSince = 0;
                    if (now - lastSay > 4000) speak(mc, pick(
                            "Сэр, угроза миновала. Возвращаюсь к плечу.",
                            "Всё чисто, сэр. Возвращаюсь на позицию.",
                            "Опасность прошла, сэр. Я рядом."));
                }
            }
            // поверхность под ногами: по цвету на карте (MapColor) — дёшево и версия-иммунно
            BlockPos bp = BlockPos.ofFloored(px, py - 0.5, pz);
            MapColor mcol = mc.world.getBlockState(bp).getMapColor(mc.world, bp);
            String terr = classify(mcol);
            if (terr != null && !terr.equals(terrain) && now - lastTerrainSay > 25000 && now - lastSay > 8000) {
                lastTerrainSay = now;
                speak(mc, pick("Сэр, наблюдение: вокруг ", "Сэр, кстати: местность — ", "Докладываю, сэр: вокруг ")
                        + terr + "."
                        + (playersNear + hostilesNear > 0
                           ? " Рядом: " + playersNear + " игрок(ов), " + hostilesNear + " враждебных." : ""));
            }
            terrain = terr;
        } catch (Throwable ignored) {
        }
    }

    /** MapColor (class_3620) → человеческое название поверхности (константы идентичны в обеих версиях). */
    private static String classify(MapColor c) {
        if (c == null) return null;
        if (c == MapColor.WATER_BLUE) return "вода";
        if (c == MapColor.PALE_GREEN || c == MapColor.EMERALD_GREEN) return "трава";
        if (c == MapColor.DIRT_BROWN) return "земля";
        if (c == MapColor.OAK_TAN) return "лес";
        if (c == MapColor.PALE_YELLOW) return "песок";
        if (c == MapColor.WHITE || c == MapColor.WHITE_GRAY) return "снег";
        if (c == MapColor.STONE_GRAY || c == MapColor.DEEPSLATE_GRAY || c == MapColor.IRON_GRAY) return "камень";
        if (c == MapColor.LICHEN_GREEN) return "мшистый камень";
        return null;
    }

    // ================= мозг 0.4.0: голос игрока =================
    /** Реакция на голос (громкость микрофона, НЕ распознавание слов): после паузы > 4 с
     *  Джарвис «просыпается» — «Слушаю вас,» (не чаще раза в 45 с). */
    private static void watchVoice(MinecraftClient mc, long now) {
        try {
            if (!VoiceMonitor.isAvailable()) return;
            boolean speaking = VoiceMonitor.isSpeaking();
            if (speaking && !prevSpeaking) speechStartedAt = now;
            if (!speaking && prevSpeaking && speechStartedAt > 0
                    && now - speechStartedAt > 400           // была настоящая речь, а не щелчок
                    && now - speechStartedAt < 20000
                    && now - lastVoiceGreet > 45000 && now - lastSay > 3000) {
                lastVoiceGreet = now;
                speak(mc, pick("Слушаю вас, сэр.", "Да, сэр?", "Я весь внимание, сэр."));
            }
            prevSpeaking = speaking;
        } catch (Throwable ignored) {
        }
    }

    // ================= мышление 0.5.0: приоритеты и советы =================
    /**
     * «Думает» раз в 2 с: оценивает ситуацию по приоритетам (критичное здоровье →
     * голод → ночь + мобы → окружение → толпа) и сам решает, стоит ли говорить.
     * Обычное размышление — не чаще раза в 60 с, критичное — 15–20 с.
     * isNight method_23886 ()Z (class_1937 — идентичен в 1.21.1/1.21.11,
     * вызов через class_638 = HIER); getHealth method_6032 и getFoodLevel
     * method_7586 уже верифицированы.
     */
    private static void think(MinecraftClient mc, long now) {
        try {
            if (now - lastThink < 2000) return;
            lastThink = now;
            int hp = (int) Math.ceil(mc.player.getHealth());
            int food = mc.player.getHungerManager().getFoodLevel();
            boolean night = false;
            try { night = mc.world.isNight(); } catch (Throwable ignored) {
            }
            String thought = null;
            boolean critical = false; // критичные реплики всегда мгновенные (не ждём модель)
            // 0.8.0: частота размышлений ИИ настраивается (aiEverySec, по умолчанию 120 с):
            // реже думает = меньше СРЕДНЯЯ нагрузка на слабый CPU
            int every = JarvisMod.CONFIG.aiEverySec == null ? 120 : JarvisMod.CONFIG.aiEverySec;
            long cd = JarvisAI.isAvailable() ? Math.max(75000, every * 1000L) : 60000;
            if (hp <= 6) {
                thought = pick(
                        "Сэр, здоровье критическое! Советую отступить и лечиться.",
                        "Сэр, вы на волоске! Отступайте и лечитесь немедленно!",
                        "Здоровье в красной зоне, сэр. Рекомендую укрытие и зелье.");
                cd = 15000;
                critical = true;
            } else if (food <= 4) {
                thought = pick(
                        "Сэр, голод критический: регенерация стоит. Перекусите.",
                        "Сэр, вы голодаете — без еды здоровье не восстановить.",
                        "Пора перекусить, сэр. Голод блокирует регенерацию.");
                cd = 20000;
                critical = true;
            } else if (night && hostilesNear > 0) {
                thought = "Сэр, ночь, и рядом враждебные. Стремно! Советую держаться света.";
            } else if (hostilesNear >= 3) {
                thought = pick(
                        "Сэр, вас окружают. Советую отступить спиной к стене.",
                        "Сэр, кольцо сжимается! Стена за спиной — ваш друг.",
                        "Кринжово как-то, сэр: окружение. Ищите узкий проход — отступайте к стене.");
            } else if (playersNear >= 4) {
                thought = "Многолюдно, сэр. На всякий случай держусь позади вас.";
            } else {
                // 0.9.0 «чуйка» нейросети: явные правила молчат — спрашиваем JarvisNet
                // (сеть с нуля, чистая математика, forward ~микросекунда, без аллокаций)
                float d = JarvisNet.danger(hp, food, night, hostilesNear, playersNear, mc.player.hurtTime > 0);
                if (d >= JarvisNet.INTUITION)
                    thought = String.format(pick(
                            "Сэр, чуйка: обстановка накаляется (опасность ~%d%%). Держу ухо востро.",
                            "Чуйка подсказывает, сэр: опасность ~%d%%. Не спускаю с них глаз.",
                            "Интуиция, сэр: опасность ~%d%%. Что-то стремно. Держусь наготове."),
                            Math.round(d * 100));
            }
            if (thought != null && now - lastThoughtSay > cd) {
                lastThoughtSay = now;
                // 0.8.0 ПРОЦЕССОРНЫЙ ПРЕДОХРАНИТЕЛЬ: если CPU системы занят сильнее aiCpuMax
                // (по умолчанию 90%) — не будим модель, отвечаем правилами. Игра важнее.
                // systemLoad() — JDK-API (com.sun.management), не Minecraft, версия-иммунно.
                double load = JarvisAI.systemLoad();
                double cpuMax = JarvisMod.CONFIG.aiCpuMax == null ? 0.90 : JarvisMod.CONFIG.aiCpuMax;
                if (critical || !JarvisAI.isAvailable() || (load >= 0 && load > cpuMax)) {
                    if (!critical && load >= 0 && load > cpuMax) JarvisMemory.countGuard(); // 0.12.0 телеметрия
                    speak(mc, thought);
                } else {
                    // ИИ-мозг: отдаём ЕМУ собранную самим Джарвисом обстановку —
                    // ответ придёт асинхронно в pollReply() (см. logic)
                    JarvisAI.requestThought(JarvisMod.CONFIG.aiProvider, JarvisMod.CONFIG.aiUrl,
                            JarvisMod.CONFIG.aiModel, JarvisMod.CONFIG.aiKey,
                            "Ситуация игрока: здоровье " + hp + "/20, голод " + food + "/20, "
                                    + (night ? "ночь" : "день")
                                    + ", рядом чужих игроков: " + playersNear
                                    + ", враждебных мобов: " + hostilesNear
                                    + ", поверхность: " + (terrain == null ? "неизвестна" : terrain)
                                    + (holdMode ? ", режим: держусь позади от угрозы" : "")
                                    + (damageCount > 0 ? ", стычек за сессию: " + damageCount : "")
                                    // 0.12.0: постоянная память (OpenJarvis-style) — ИИ «помнит» игрока
                                    + (JarvisMemory.notesForAI().isEmpty() ? "" : ". Память: " + JarvisMemory.notesForAI())
                                    + ". Дай короткую реплику-совет по обстановке.");
                }
            }
        } catch (Throwable ignored) {
        }
    }

    // ================= /джарвис — прямой вопрос игрока (0.11.0; память 0.12.0) =================
    /** Начало сессии (для сводки). */
    private static final long sessionStartAt = System.currentTimeMillis();

    /** Перехват команды /джарвис <вопрос> до отправки на сервер (см. ChatCommandMixin).
     *  0.12.0 (по мотивам OpenJarvis): память и сводка сессии — локально, без ИИ.
     *  Вопрос уходит в ИИ-мозг (Ollama/облако), ответ придёт в pollReply() → speak(). */
    public static void onAsk(String question) {
        try {
            MinecraftClient mc = MinecraftClient.getInstance();
            if (question.isEmpty()) {
                speak(mc, "Сэр, команды: /джарвис <вопрос>, /джарвис запомни <текст> — в постоянную память, /джарвис память, /джарвис сводка, /джарвис забудь всё.");
                return;
            }
            String lower = question.toLowerCase();
            // ---- память (OpenJarvis-style: помнит игрока между сессиями) ----
            if (lower.startsWith("запомни")) {
                String note = question.substring(7).trim();
                String saved = JarvisMemory.addNote(note);
                speak(mc, saved == null ? "Сэр, что именно запомнить?"
                        : "Запомнил, сэр: " + saved + ".");
                return;
            }
            if (lower.startsWith("память")) {
                String notes = JarvisMemory.recentNotes(3);
                speak(mc, notes.isEmpty() ? "Сэр, память пуста. Скажите: /джарвис запомни …"
                        : "В памяти, сэр: " + notes + ".");
                return;
            }
            if (lower.startsWith("забудь")) {
                JarvisMemory.forgetAll();
                speak(mc, "Память очищена, сэр.");
                return;
            }
            // ---- сводка сессии (аналог morning digest, локально, 0 нагрузки) ----
            if (lower.startsWith("сводка")) {
                long min = (System.currentTimeMillis() - sessionStartAt) / 60000L;
                String gut = String.valueOf(Math.round(JarvisNet.danger(
                        (int) Math.ceil(mc.player.getHealth()),
                        mc.player.getHungerManager().getFoodLevel(), false,
                        hostilesNear, playersNear, mc.player.hurtTime > 0) * 100));
                speak(mc, "Сэр, сводка: сессия " + min + " " + (min % 10 == 1 && min % 100 != 11 ? "минута" : "минут")
                        + ", стычек за сессию: " + damageCount
                        + ", мыслей ИИ всего: " + JarvisMemory.thoughtCount()
                        + ", сессий я помню: " + JarvisMemory.sessionCount()
                        + ", заметок в памяти: " + JarvisMemory.noteCount()
                        + ", чуйка сейчас: " + gut + "%.");
                return;
            }
            // ---- обычный вопрос в ИИ ----
            boolean ok = JarvisMod.CONFIG.aiEnabled == Boolean.TRUE
                    && JarvisAI.ask(JarvisMod.CONFIG.aiProvider, JarvisMod.CONFIG.aiUrl,
                            JarvisMod.CONFIG.aiModel, JarvisMod.CONFIG.aiKey, question);
            speak(mc, ok ? pick("Принято, сэр. Думаю...", "Секундочку, сэр...", "Обдумываю, сэр.")
                    : pick("Сэр, мозг занят или недоступен (KoboldCpp/Ollama/облако). Повторите позже.",
                           "Сэр, ИИ-мозг молчит — запущен ли KoboldCpp или Ollama? Повторите позже.",
                           "Сэр, без мозга никак. Проверьте локальный ИИ и повторите."));
        } catch (Throwable ignored) {
        }
    }

    // ================= ввод =================
    private static void handleKeys(MinecraftClient mc) {
        boolean j = GLFW.glfwGetKey(window, GLFW.GLFW_KEY_J) == GLFW.GLFW_PRESS;
        if (j && !prevJ) {
            boolean ctrl = GLFW.glfwGetKey(window, GLFW.GLFW_KEY_LEFT_CONTROL) == GLFW.GLFW_PRESS
                    || GLFW.glfwGetKey(window, GLFW.GLFW_KEY_RIGHT_CONTROL) == GLFW.GLFW_PRESS;
            boolean shift = GLFW.glfwGetKey(window, GLFW.GLFW_KEY_LEFT_SHIFT) == GLFW.GLFW_PRESS
                    || GLFW.glfwGetKey(window, GLFW.GLFW_KEY_RIGHT_SHIFT) == GLFW.GLFW_PRESS;
            if (ctrl && shift) JarvisHands.screenshot(); // 0.10.0: снимок экрана (java.awt.Robot, daemon)
            else if (ctrl) toggleOrb(mc);
            else if (shift) switchGameMode(mc);
            else report(mc);
        }
        prevJ = j;
    }

    /** Ctrl+J — показать/скрыть шар (настройка сохраняется; голос и команды работают всегда). */
    private static void toggleOrb(MinecraftClient mc) {
        try {
            if (System.currentTimeMillis() - lastSay < 1000) return;
            JarvisConfig cfg = JarvisMod.CONFIG;
            cfg.showOrb = !cfg.showOrb;
            cfg.save();
            speak(mc, cfg.showOrb ? pick("Шар возвращается, сэр.", "Возвращаюсь на плечо, сэр.")
                                  : pick("Скрываю шар, сэр. Я на связи.", "Ухожу в тень — но на связи, сэр."));
        } catch (Throwable ignored) {
        }
    }

    /** Доклад: здоровье, голод, координаты, FPS. */
    private static void report(MinecraftClient mc) {
        try {
            if (System.currentTimeMillis() - lastSay < 2000) return;
            int hp = (int) Math.ceil(mc.player.getHealth());
            int food = mc.player.getHungerManager().getFoodLevel();
            String hpState = hp <= 6 ? "здоровье критическое! " : "";
            String env = "";
            if (playersNear + hostilesNear > 0)
                env = " Вижу: " + playersNear + " игрок(ов), " + hostilesNear + " враждебных.";
            if (holdMode) env = env + " Режим: держусь позади.";
            // 0.9.0: «чуйка» нейросети JarvisNet — оценка опасности обстановки 0..1
            boolean night = false;
            try { night = mc.world.isNight(); } catch (Throwable ignored) {
            }
            float gut = JarvisNet.danger(hp, food, night, hostilesNear, playersNear, mc.player.hurtTime > 0);
            env = env + String.format(" Чуйка: %d%%.", Math.round(gut * 100));
            env = env + JarvisMemory.telemetry(); // 0.12.0: учёт мыслей ИИ и предохранителя
            // 0.10.0 «руки»: время и погода (погода — только если aiCity задан; кэш 10 мин, fetch в daemon-потоке)
            env = env + " Время " + JarvisHands.clock() + ".";
            String wx = JarvisHands.weather();
            if (wx != null) env = env + " " + wx;
            // 0.12.5: тревоги UA — только при русской системе (анализатор языка) и включённом модуле
            if ("ru".equals(java.util.Locale.getDefault().getLanguage())
                    && JarvisMod.CONFIG.aiAlerts == Boolean.TRUE) {
                String al = JarvisAlerts.reportLine();
                if (al != null) env = env + " " + al;
            }
            String brain = JarvisAI.isAvailable()
                    ? ("ollama".equalsIgnoreCase(String.valueOf(JarvisMod.CONFIG.aiProvider))
                       ? "ИИ (Ollama) активен." : "ИИ (облако: " + JarvisMod.CONFIG.aiProvider + ") активен.")
                    : "правила.";
            env = env + " Мозг: " + brain;
            if (damageCount > 0)
                env = env + " За сессию: " + damageCount + " "
                        + (damageCount % 10 == 1 && damageCount % 100 != 11 ? "стычка" : "стычек") + ".";
            speak(mc, String.format(pick(
                    "%sСэр, здоровье %d из 20. Голод %d. Координаты: %d, %d, %d. %d кадров в секунду.%s",
                    "%sДоклад, сэр: здоровье %d из 20, голод %d, координаты %d, %d, %d, %d FPS.%s"),
                    hpState, hp, food,
                    (int) mc.player.getX(), (int) mc.player.getY(), (int) mc.player.getZ(),
                    mc.getCurrentFps(), env));
        } catch (Throwable ignored) {
        }
    }

    /** Текущее предположение о режиме: true = креатив. Проверять PlayerEntity.isCreative() нельзя:
     *  в 1.21.1 это method_7337, в 1.21.11 метод перенесён (method_68878) — прямой вызов сломан. */
    private static boolean creativeState = false;

    /** Смена режима: шлём команду «вслепую» по внутреннему toggle-состоянию
     *  (sendChatCommand method_45730 (Ljava/lang/String;)V идентичен в 1.21.1/1.21.11;
     *  sendCommand method_45731 удалён в 1.21.11). */
    private static void switchGameMode(MinecraftClient mc) {
        try {
            if (System.currentTimeMillis() - lastSay < 2000) return;
            creativeState = !creativeState;
            String cmd = creativeState ? "gamemode creative" : "gamemode survival";
            if (mc.player.networkHandler != null) {
                mc.player.networkHandler.sendChatCommand(cmd);
                speak(mc, creativeState ? pick("Переключаю в креатив, сэр. Строй.", "Креатив включён, сэр. Творите.")
                                    : pick("Переключаю в выживание, сэр. Осторожнее там.", "Выживание, сэр. Осторожнее там."));
            }
        } catch (Throwable ignored) {
        }
    }

    // ================= озвучка =================
    /** Диктор (голос) + дублирование в чат. method_19788 / method_1812 идентичны в обеих версиях. */
    /** 0.12.2: разнообразие реплик — вызывается ТОЛЬКО из событий (не из кадра), аллокаций в кадре нет. */
    private static final java.util.Random SAY_RND = new java.util.Random();
    private static String pick(String... v) { return v[SAY_RND.nextInt(v.length)]; }

    private static void speak(MinecraftClient mc, String s) {
        lastSay = System.currentTimeMillis();
        try {
            if (JarvisMod.CONFIG.voice) {
                mc.getNarratorManager().narrate(s);
            }
        } catch (Throwable ignored) {
        }
        try {
            if (mc.inGameHud != null) {
                mc.inGameHud.getChatHud().addMessage(Text.literal("§bДжарвис§f: " + s));
            }
        } catch (Throwable ignored) {
        }
    }

    private static String plural(int n) {
        if (n % 10 == 1 && n % 100 != 11) return "секунда";
        if (n % 10 >= 2 && n % 10 <= 4 && (n % 100 < 10 || n % 100 >= 20)) return "секунды";
        return "секунд";
    }

    // ================= мышь =================
    private static void updateMouse(MinecraftClient mc) {
        try {
            int fbW = mc.getWindow().getWidth();
            int scW = mc.getWindow().getScaledWidth();
            if (fbW > 0 && scW > 0) mouseScale = (double) fbW / (double) scW;
            double[] xs = new double[1], ys = new double[1];
            GLFW.glfwGetCursorPos(window, xs, ys);
            mouseX = xs[0] / mouseScale;
            mouseY = ys[0] / mouseScale;
        } catch (Throwable ignored) {
        }
    }

    // ================= рендер шара (НАСТОЯЩИЙ 3D в мире) =================
    /**
     * Шар живёт в мировых координатах: летает по орбите вокруг игрока (радиус 2.2 блока,
     * период ~7 с) с вертикальным бобом. Каждый кадр проецируется на экран чистой
     * математикой (позиция глаз игрока + yaw/pitch + FOV) — без миксинов рендера,
     * без Camera.getPos (удалён в 1.21.11) и без конфликтов с Sodium.
     *
     * Честный 3D: уменьшается с расстоянием (перспективный радиус), исчезает за камерой
     * (z_v < 0.4) и ЗА СТЕНАМИ (трассировка луча глазами игрока → шар по 12 точкам,
     * BlockPos.ofFloored method_49637 + getBlockState method_8320 + isAir method_26215).
     *
     * Все API идентичны в 1.21.1 и 1.21.11:
     *   getEyePos method_33571, getYaw method_36454, getPitch method_36455,
     *   getFov method_41808 + SimpleOption.getValue method_41748, Vec3.x/y/z = field_1352/1351/1350.
     * Спутники летают вокруг шара в 3D и корректно уходят ЗА него и ВПЕРЕДИ.
     */
    private static void draw(DrawContext ctx, MinecraftClient mc) {
        final int sw = mc.getWindow().getScaledWidth();
        final int sh = mc.getWindow().getScaledHeight();

        // Ctrl+J или бой — шар не рисуем (голос и команды Джарвиса работают всегда);
        // 0.12.8: если жива 3D-сфера из VertexCore (vcore 1.0.14+) — 2D-шар не рисуем,
        // иначе на экране два Джарвиса (сфера + плоский шар)
        if (!JarvisMod.CONFIG.showOrb || t < combatUntil || holo3dAlive()) return;

        // --- камера: глаза игрока + yaw/pitch ---
        double ex = mc.player.getEyePos().x;
        double ey = mc.player.getEyePos().y;
        double ez = mc.player.getEyePos().z;
        double yawR = Math.toRadians(mc.player.getYaw());
        double pitchR = Math.toRadians(mc.player.getPitch());

        // --- цель шара в мире: у ЛЕВОГО ПЛЕЧА игрока (yaw-относительно) — не лезет в прицел в PvP;
        // в holdMode (угроза рядом) — отступает на 6 блоков ЗА СПИНУ и ниже, чтобы не отвлекать;
        // при повороте камере шар плавно «догоняет» (lerp 0.08), при беге отстаёт — живой компаньон
        // 0.12.1 ФИКС: в мирном режиме -0.7 = чуть ВПЕРЕДИ плеча (было 1.4 позади плоскости
        // глаз → глубина zv была отрицательной → «за камерой» → шар исчезал через секунду);
        double back = holdMode ? 6.0 : -0.7;  // назад от игрока (отрицательное = впереди)
        double side = holdMode ? 2.0 : 1.8;   // влево
        double tx = mc.player.getX() + Math.cos(yawR) * side + Math.sin(yawR) * back;
        double ty = mc.player.getY() + (holdMode ? 1.2 : 1.6) + Math.sin(t / 450.0) * 0.12;
        double tz = mc.player.getZ() + Math.sin(yawR) * side - Math.cos(yawR) * back;
        if (Double.isNaN(orbWX)) { orbWX = tx; orbWY = ty; orbWZ = tz; }
        orbWX += (tx - orbWX) * 0.08;
        orbWY += (ty - orbWY) * 0.08;
        orbWZ += (tz - orbWZ) * 0.08;
        double sY = Math.sin(yawR), cY = Math.cos(yawR);
        double sP = Math.sin(pitchR), cP = Math.cos(pitchR);
        // forward / right / up камеры
        double fx = -sY * cP, fy = -sP, fz = cY * cP;            // взгляд
        double rx = -cY, ry = 0.0, rz = -sY;                     // вправо
        double ux = -sY * sP, uy = cP, uz = cY * sP;             // вверх (= right × forward)

        // --- вектор глаз → шар в базисе камеры ---
        double vx = orbWX - ex, vy = orbWY - ey, vz = orbWZ - ez;
        double zv = vx * fx + vy * fy + vz * fz;                 // глубина
        if (zv < 0.4) return;                                    // за камерой
        double xv = vx * rx + vy * ry + vz * rz;
        double yv = vx * ux + vy * uy + vz * uz;

        // --- проекция ---
        double fov;
        try { fov = mc.options.getFov().getValue(); } catch (Throwable ignored) { fov = 70.0; }
        double focal = (sh * 0.5) / Math.tan(Math.toRadians(fov) * 0.5);
        double sx = sw * 0.5 + xv / zv * focal;
        double sy = sh * 0.5 - yv / zv * focal;
        int r = clampPx(0.5 * ORB_DIAM * focal / zv, 2, 24);     // перспективный радиус

        // --- спутники в 3D: рисуем задние ДО шара ---
        double sa = (t % 5200) / 5200.0 * Math.PI * 2.0;
        long backMask = 0;
        double[] satX = new double[2], satY = new double[2], satZ = new double[2];
        int[] satPx = new int[2], satPy = new int[2], satSz = new int[2];
        for (int k = 0; k < 2; k++) {
            double a = sa + Math.PI * k;
            satX[k] = orbWX + Math.cos(a) * 0.85;
            satY[k] = orbWY + Math.sin(a * 1.7) * 0.2;
            satZ[k] = orbWZ + Math.sin(a) * 0.85;
            double svx = satX[k] - ex, svy = satY[k] - ey, svz = satZ[k] - ez;
            double szv = svx * fx + svy * fy + svz * fz;
            if (szv < 0.4) { backMask |= 1L << k; continue; }    // за камерой
            double sxv = svx * rx + svy * ry + svz * rz;
            double syv = svx * ux + svy * uy + svz * uz;
            satPx[k] = (int) Math.round(sw * 0.5 + sxv / szv * focal);
            satPy[k] = (int) Math.round(sh * 0.5 - syv / szv * focal);
            satSz[k] = clampPx(0.09 * focal / szv, 1, 3);
            if (szv > zv) {                                      // дальше шара — рисуем сейчас
                backMask |= 1L << k;
                ctx.fill(satPx[k] - satSz[k], satPy[k] - satSz[k],
                        satPx[k] + satSz[k] + 1, satPy[k] + satSz[k] + 1, 0xFF66F2FF);
            }
        }

        int cx = (int) Math.round(sx), cy = (int) Math.round(sy);

        // --- проверка стен: луч глаза → шар ---
        // 0.12.1: в holdMode шар за стеной не исчезает полностью — скромный призрак
        // (сэр видит, что Джарвис рядом и держится позади, но шар не отвлекает от боя)
        if (occluded(mc, ex, ey, ez, orbWX, orbWY, orbWZ)) {
            if (!holdMode) return;             // мирный режим — честно прячем за стеной
            ring(ctx, cx, cy, 3, 0x50E53A3A);  // holdMode — тусклый призрак (полупрозрачный красный)
            fillCircle(ctx, cx, cy, 2, 0x50FF5050);
            return;
        }

        // --- скан-импульс: после разведки (каждые 5 с) по шару пробегает циановое кольцо ---
        long sinceScan = t - lastScan;
        if (sinceScan >= 0 && sinceScan < 900) {
            int a = 0x66 - (int) (0x60 * sinceScan / 900);       // 0x66 → 0x06
            ring(ctx, cx, cy, r + 2 + (int) (sinceScan / 60), (a << 24) | 0x00D4FF);
        }

        // --- ДУГОВОЙ РЕАКТОР (как в фильме): ореол → корпус → катушки → диск → ядро;
        // holdMode — красный режим; голос (vg) — ореол ярче, катушки быстрее, ядро пульсирует ---
        double vg = VoiceMonitor.getLevel();
        fillCircle(ctx, cx, cy, r + 4 + (int) (vg * 3),
                ((0x1E + (int) (0x46 * vg)) << 24) | (holdMode ? 0xFF2020 : 0x00D4FF));
        ring(ctx, cx, cy, r + 1, holdMode ? 0x7AE53A3A : 0x7A00E5FF);
        fillCircle(ctx, cx, cy, r, holdMode ? 0x5C2E0202 : 0x5C00202E);
        // 3 вращающиеся катушки-дуги (70° каждая); голос ускоряет, угроза замедляет
        long coilPeriod = holdMode ? 9000 : (long) (6000.0 / (1.0 + 1.3 * vg));
        double base = (t % coilPeriod) / (double) coilPeriod * Math.PI * 2.0;
        for (int k = 0; k < 3; k++) {
            drawArc(ctx, cx, cy, Math.max(2, r - 2), base + k * 2.0944, 1.22, 8,
                    k == 0 ? (holdMode ? 0xCCFF3A3A : 0xCC00E5FF) : (holdMode ? 0x8CE82828 : 0x8C00CCE8));
        }
        ring(ctx, cx, cy, Math.max(1, (int) (r * 0.55)), holdMode ? 0x8CE82E2E : 0x8C00BFE8);
        int q = Math.max(1, (int) (r * 0.42));                   // светящийся диск
        fillCircle(ctx, cx, cy, q, holdMode ? 0xFFFF3A3A : 0xFF00D4FF);
        int h = Math.max(1, (int) (r * 0.20) + (int) (vg * 1.5)); // белое ядро пульсирует от голоса
        fillCircle(ctx, cx, cy, h, 0xFFCFF9FF);
        int hl = Math.max(1, r / 6);                             // блик сверху-слева
        ctx.fill(cx - r / 2, cy - r / 2 - hl, cx - r / 2 + hl, cy - r / 2, 0x99FFFFFF);

        // --- «глаз» смотрит на игрока (мы у центра кадра) ---
        int esz = Math.max(1, r / 5);
        ctx.fill(cx - esz, cy - esz, cx + esz + 1, cy + esz + 1, 0xFF04303C);
        ctx.fill(cx, cy, cx + 1, cy + 1, 0xFF7DF9FF);

        // --- передние спутники ПОВЕРХ шара ---
        for (int k = 0; k < 2; k++) {
            if ((backMask & (1L << k)) != 0) continue;
            ctx.fill(satPx[k] - satSz[k], satPy[k] - satSz[k],
                    satPx[k] + satSz[k] + 1, satPy[k] + satSz[k] + 1, 0xFF66F2FF);
        }
    }

    /** 3D-сфера из VertexCore (vcore 1.0.14+) жива? — свойство vertex.holo3d обновляет vcore каждый кадр. */
    private static boolean holo3dAlive() {
        try {
            String v = System.getProperty("vertex.holo3d");
            return v != null && System.currentTimeMillis() - Long.parseLong(v) < 600;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** Дуга из «segments» квадов — катушки дугового реактора (без аллокаций, только sin/cos). */
    private static void drawArc(DrawContext ctx, int cx, int cy, int rad,
                                double start, double sweep, int segments, int color) {
        double px = cx + Math.cos(start) * rad, py = cy + Math.sin(start) * rad;
        for (int i = 1; i <= segments; i++) {
            double a = start + sweep * i / segments;
            double nx = cx + Math.cos(a) * rad, ny = cy + Math.sin(a) * rad;
            int x0 = (int) Math.round(Math.min(px, nx)), x1 = (int) Math.round(Math.max(px, nx));
            int y0 = (int) Math.round(Math.min(py, ny)), y1 = (int) Math.round(Math.max(py, ny));
            if (x1 == x0) x1 = x0 + 1;
            if (y1 == y0) y1 = y0 + 1;
            ctx.fill(x0, y0, x1 + 1, y1 + 1, color);
            px = nx; py = ny;
        }
    }

    /** Луч глаз → шар: 12 проб BlockPos.ofFloored(DDD) method_49637 + getBlockState method_8320 + isAir method_26215 (идентичны в обеих версиях). */
    private static boolean occluded(MinecraftClient mc, double ex, double ey, double ez,
                                    double ox, double oy, double oz) {
        try {
            double dx = ox - ex, dy = oy - ey, dz = oz - ez;
            final int n = 14;
            for (int i = 2; i < n; i++) {                        // первые ~14% — пропускаем (голова игрока)
                double f = i / (double) n;
                if (!mc.world.getBlockState(
                        net.minecraft.util.math.BlockPos.ofFloored(ex + dx * f, ey + dy * f, ez + dz * f)
                ).isAir()) return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static int clampPx(double v, int min, int max) {
        return v < min ? min : (v > max ? max : (int) Math.round(v));
    }

    /** Заполненный круг радиуса r: r*2 fill-вызовов, только целочисленная математика. */
    private static void fillCircle(DrawContext ctx, int cx, int cy, int r, int color) {
        for (int i = -r; i <= r; i++) {
            int half = (int) Math.round(Math.sqrt(r * (double) r - i * (double) i));
            ctx.fill(cx - half, cy + i, cx + half, cy + i + 1, color);
        }
    }

    /** Кольцо (тонкая окружность) — 4 квада на строку, тоже по таблице. */
    private static void ring(DrawContext ctx, int cx, int cy, int r, int color) {
        for (int i = -r; i <= r; i++) {
            int half = (int) Math.round(Math.sqrt(r * r - i * i));
            int inner = Math.max(0, (int) Math.round(Math.sqrt(Math.max(0, (r - 1) * (r - 1) - i * i))));
            if (half <= inner) continue;
            ctx.fill(cx - half, cy + i, cx - inner, cy + i + 1, color);
            ctx.fill(cx + inner + 1, cy + i, cx + half + 1, cy + i + 1, color);
        }
    }
}
