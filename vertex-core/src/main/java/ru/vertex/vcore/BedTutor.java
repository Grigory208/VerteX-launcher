package ru.vertex.vcore;

import net.minecraft.block.BedBlock;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 1.0.11: самоучитель по бедварсу. Две части:
 *
 *  1) Уроки: команда /бедварс [тема|номер|слово] в чате + вкладка «Бедварс» в меню
 *     (правый Shift). Темы: тактики раша, защита кровати, экономика, ПВП и словарь.
 *     Текст написан по общепринятой практике бедварса; цены/апгрейды зависят от
 *     сервера — в уроках это честно оговорено, точных цифр нет.
 *
 *  2) Подсветка: если рядом (радиус 5 блоков) есть кровать — рисуем контуры
 *     рекомендованной защиты: жёлтый — пол под кроватью, зелёный — стены,
 *     голубой — крыша. Серый контур — там уже стоит блок.
 *     ЧЕСТНОЕ ОГРАНИЧЕНИЕ: это проекция блоков на экран (не 3D-контуры мирового
 *     рендера), FOV берётся из настроек игры — при спринте/скорости игра временно
 *     меняет FOV, и контуры чуть «плывут». Кровать ищется только рядом с вами.
 *
 * Версионная устойчивость: НОВЫЕ MC-API проверены по обоим маппингам
 * (tiny official->intermediary + client-1.21.1.jar и client-1.21.11.jar):
 *   - GameOptions.getFov       = method_41808 ()Lclass_7172; — есть в обоих;
 *   - SimpleOption.getValue    = method_41753 ()Ljava/lang/Object; — в обоих;
 *   - BlockState.getBlock      = method_26204 ()Lclass_2248; — в обоих;
 *   - BlockPos.ofFloored(DDD)  = method_49637 — в обоих (уже использовался);
 *   - getEyePos/getYaw/getPitch, fill, isAir, getBlockState, addMessage —
 *     верифицированы раньше (эталон vcore BAD 0 | HIER 20).
 *   - Классы class_2245 (BedBlock), class_2248, class_2680, class_4970 есть
 *     в обоих client-jar (instanceof по class-референсу безопасен).
 * Всё в try/catch — падение подсветки не роняет HUD.
 */
public final class BedTutor {
    private BedTutor() {}

    // ================================================================ КОНТЕНТ
    static final String[] TOPICS = {
            "Тактики раша", "Защита кровати", "Экономика", "ПВП и словарь"
    };

    /** LESSONS[тема][урок] — строка 0 = заголовок. Строки <= 38 символов. */
    static final String[][][] LESSONS = {
        { // 0: Тактики раша
            {"Первый раш",
             "Цель первого раша: сломать чужую",
             "кровать раньше, чем враг обложится",
             "камнем. Собери 16-24 железа:",
             "блоки + каменная кирка.",
             "Иди по краю карты, не через центр.",
             "На чужом мосту приседай (Shift),",
             "чтобы не скинули в пустоту.",
             "У врага уже шерсть? Сначала кирка.",
             "Один не пробиваешь — отступи и",
             "вернись с товарищем: вдвоём ломать",
             "быстрее, чем одному бить стены."},
            {"Мосты",
             "Шахтный мост: зажми Shift и двигайся",
             "спиной, ставя блоки под себя.",
             "Медленно, но не падаешь — база.",
             "Джук-мост: без Shift, тыкая блок",
             "в край. Быстро и стремно: тренировки",
             "в одиночном мире, потом в бою.",
             "Через центр ходи только с командой:",
             "там фармят изумруды и любят ловить",
             "одиночек. Смотри по сторонам —",
             "за спиной часто выезжают враги."},
            {"Когда ломать кровать",
             "Иди ломать, когда: враг один и далеко",
             "от базы; его команда дерётся в центре;",
             "у тебя есть блоки на отход и перл.",
             "Порядок: сначала выбей защитника,",
             "потом ломай кровать, потом добивай.",
             "Кровать без защитника — открытая",
             "дверь: не зевай и не грабь сундук,",
             "ломай кровать первым делом.",
             "Видишь 2+ врагов возвращаются —",
             "уходи перлом, кровать подождёт."},
            {"Когда НЕ идти",
             "Не раша, если: нет блоков; у врага",
             "обсидиан, а у тебя нет алмазной кирки;",
             "тебя уже заметили; ты один против",
             "двоих; у тебя меньше 6 сердец.",
             "Лучше отступи: нафарми железа,",
             "купи броню и перлы. Раш без гарантии",
             "— это просто подарок врагу. Смерть",
             "без своей кровати = вылет из игры."}
        },
        { // 1: Защита кровати
            {"Слои защиты",
             "Классические слои (снаружи внутрь):",
             "1) шерсть — дёшево и быстро;",
             "2) эндер-камень — нужна кирка,",
             "долбится долго; 3) дерево — нужен",
             "топор; 4) обсидиан — только",
             "алмазная кирка.",
             "Клади дорогой слой ВНУТРЬ: пока у",
             "врага нет алмазной кирки, обсидиан",
             "не откроется. Порядок зависит",
             "от сервера — цены везде разные."},
            {"Почему первый слой дешёвый",
             "Первый слой сломают в любом случае.",
             "Он нужен, чтобы выиграть время и",
             "потратить врага: пусть долбится",
             "о дешёвую шерсть, пока ты прибегаешь.",
             "Дорогое прячь под дешёвым: кирка",
             "у врага одна — что она сломает,",
             "то и сломает. Шерсть ставится в 4",
             "секунды — дешевле, чем терять кровать",
             "во время похода в центр."},
            {"Перлы и отход",
             "Держи при себе 1 эндер-перл: если",
             "твою кровать выбили, перл в сторону",
             "острова спасает жизнь.",
             "Перлом можно и врываться: перл за",
             "спину защитника, удар с неба —",
             "и он в пустоте.",
             "После каждого боя докупай блоки.",
             "Игрок без блоков — мишень: отойти",
             "будет некуда."},
            {"Подсветка VertexCore",
             "Подсветка показывает, КУДА ставить",
             "блоки вокруг кровати:",
             "жёлтый — пол под кроватью;",
             "зелёный — стены по бокам;",
             "голубой — крыша сверху.",
             "Серый контур — блок уже стоит.",
             "Включение: правый Shift — вкладка",
             "«Бедварс» — «Подсветка кровати»,",
             "или команда /бедварс подсветка.",
             "Честно: кровать ищется только рядом",
             "с вами (5 блоков) — подойди к базе.",
             "Это проекция на экран: при спринте",
             "контуры чуть плывут — это не лаги."}
        },
        { // 2: Экономика
            {"Первые покупки",
             "Порядок на старте: 1) 16-32 блока,",
             "2) каменная кирка, 3) каменный топор,",
             "4) броня.",
             "Кирка важнее топора: сломанная чужая",
             "кровать = победа, дерево — потом.",
             "Не копи железо «на потом»: лежачее",
             "железо — это чужой раш на твою базу.",
             "Ножницы, если берёте шерсть/дерево:",
             "срезка быстрее ударов киркой."},
            {"Генераторы",
             "База: железо идёт часто, золото реже.",
             "Железо — блоки и каменные инструменты,",
             "золото — броня и файерболы.",
             "Алмазы: боковые острова с искристым",
             "генератором. Тратятся на апгрейды",
             "ВСЕЙ команды — не жадничай.",
             "Изумруды: только центр, идут медленно.",
             "За них — перлы и сильное оружие",
             "(цены зависят от сервера, смотри",
             "магазин на своей карте)."},
            {"Что качать команде",
             "Апгрейды за алмазы обычно такие:",
             "ускорение копания, защита брони,",
             "быстрые генераторы.",
             "Первым качай ускорение копания —",
             "чужой деф вскроешь заметно быстрее.",
             "Договаривайся в чате: если каждый",
             "тащит алмазы себе, у команды не будет",
             "ни апгрейдов, ни порядка."},
            {"Финал",
             "«Финал» — остались 2 команды. К этому",
             "моменту у тебя должны быть: перл,",
             "блоки, кирка и полная броня.",
             "В финале не шарахайся по центру: там",
             "ловят. Иди вместе с командой, кровать",
             "врага ищи через туннель или с боку.",
             "Смерть без кровати = вылет, поэтому",
             "рискуй только когда есть чем отойти."}
        },
        { // 3: ПВП и словарь
            {"Драки на мостах",
             "На мосту бей первым: первый удар",
             "сбивает врага с ритма.",
             "Двигайся влево-вправо (страфы)",
             "и не стой на краю: подножка решает.",
             "Врага без блоков скинь в пустоту,",
             "но сам вниз не смотри: смотришь вниз",
             "— упал. Держи камеру на враге.",
             "Проигрываешь — отступай спиной,",
             "ставя блоки: уйдёшь и выживешь."},
            {"Огненный шар",
             "Файербол (за золото) отбрасывает",
             "врага и ломает мосты: попади в мост",
             "под врагом — он улетит.",
             "Защита: если файербол летит в тебя",
             "на мосту, ударь по нему — взрыв",
             "отбросит и шар, и хозяина.",
             "Шаром можно бустить себя: встань",
             "сзади и попади под ноги в прыжке —",
             "полетишь вперёд на чужой остров."},
            {"Клатчи",
             "Клатч — спастись в падении.",
             "Блок-клатч: в падении поставь блок",
             "под ноги в момент до земли.",
             "Перл-клатч: кинь перл в платформу",
             "за миг до удара — телепорт спасает.",
             "Тренируй в одиночном мире: прыгай",
             "с высоты и лови блок. 10 минут",
             "тренировки = куча спасённых жизней.",
             "Без тренировки клатч — это просто",
             "красивая смерть."},
            {"Словарь бедварса",
             "Раш — быстрая атака на базу.",
             "Деф — защита своей кровати.",
             "Туннель — крытый мост (не прострелить)",
             "Клатч — спасение блоком/перлом.",
             "Джук — мост без приседания.",
             "Бридж — мост. Спидбридж — быстрый",
             "мост без Shift. Годбридж — мост",
             "в идеальном ритме шага.",
             "Ко-пуш (co-op push) — атака всей",
             "командой разом.",
             "Финал(ка) — конец игры, осталось",
             "1-2 команды. Инвиз — зелье невидимости"}
        }
    };

    // ============================================================ КОМАНДА
    /** /бедварс <аргументы> — вызывается из BedCommandMixin (перехват до сервера). */
    public static void command(String args) {
        try {
            List<String> out = buildReply(args == null ? "" : args);
            MinecraftClient mc = MinecraftClient.getInstance();
            if (mc == null || mc.inGameHud == null) return;
            for (String line : out) {
                mc.inGameHud.getChatHud().addMessage(Text.literal(line));
            }
        } catch (Throwable t) {
            HudRenderer.logErr(t);
        }
    }

    /** Текст ответа (без MC — для smoke-тестов). */
    static List<String> buildReply(String raw) {
        List<String> out = new ArrayList<>();
        String q = key(raw.trim());
        if (q.isEmpty()) {
            out.add("§6[Бедварс]§f Самоучитель. Темы:");
            for (int t = 0; t < TOPICS.length; t++) {
                out.add("  §e" + (t + 1) + "§f. " + TOPICS[t] + " — " + LESSONS[t].length + " ур.");
            }
            out.add("§7/бедварс <тема> — уроки, /бедварс <тема> <урок> — открыть,");
            out.add("§7/бедварс <слово> — поиск, /бедварс подсветка — вкл/выкл контуры.");
            return out;
        }
        if (q.equals("подсветка") || q.equals("свет") || q.equals("glow")) {
            VertexCore.CONFIG.bedGlow = !VertexCore.CONFIG.bedGlow;
            VertexCore.CONFIG.save();
            out.add("§6[Бедварс]§f Подсветка кровати: "
                    + (VertexCore.CONFIG.bedGlow ? "§aВКЛ§f (жёлтый — пол, зелёный — стены, голубой — крыша)" : "§cВЫКЛ"));
            return out;
        }
        // "<тема>", "<тема> <урок>" или "<слово> ..."
        String[] parts = q.split(" ");
        if (isNum(parts[0])) {
            int t = Integer.parseInt(parts[0]) - 1;
            if (t < 0 || t >= TOPICS.length) {
                out.add("§6[Бедварс]§f Нет такой темы. Темы 1-" + TOPICS.length + ".");
                return out;
            }
            if (parts.length >= 2 && isNum(parts[1])) {
                int l = Integer.parseInt(parts[1]) - 1;
                if (l < 0 || l >= LESSONS[t].length) {
                    out.add("§6[Бедварс]§f В теме «" + TOPICS[t] + "» уроков: " + LESSONS[t].length + ".");
                    return out;
                }
                for (String line : LESSONS[t][l]) out.add("§6[Бедварс]§f " + line);
                out.add("§7(/бедварс " + (t + 1) + " — список уроков темы)");
                return out;
            }
            out.add("§6[Бедварс]§f " + TOPICS[t] + ":");
            for (int l = 0; l < LESSONS[t].length; l++) {
                out.add("  §e" + (t + 1) + " " + (l + 1) + "§f. " + LESSONS[t][l][0]);
            }
            out.add("§7(/бедварс " + (t + 1) + " <номер> — открыть урок)");
            return out;
        }
        // поиск по тексту уроков
        int found = 0;
        for (int t = 0; t < TOPICS.length && found < 8; t++) {
            for (int l = 0; l < LESSONS[t].length && found < 8; l++) {
                StringBuilder sb = new StringBuilder(TOPICS[t]).append(' ');
                for (String line : LESSONS[t][l]) sb.append(line).append(' ');
                if (key(sb.toString()).contains(q)) {
                    out.add("  §e" + (t + 1) + " " + (l + 1) + "§f. " + LESSONS[t][l][0]);
                    found++;
                }
            }
        }
        if (found == 0) out.add("§6[Бедварс]§f По «" + raw.trim() + "» ничего. /бедварс — все темы.");
        else out.add("§7(/бедварс <тема> <урок> — открыть)");
        return out;
    }

    private static boolean isNum(String s) {
        if (s == null || s.isEmpty()) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') return false;
        }
        return true;
    }

    /** нормализация: нижний регистр + ё->е (как в filterCities). */
    private static String key(String s) {
        return s.toLowerCase(Locale.ROOT).replace('ё', 'е');
    }

    // ==================================================== ПОДСВЕТКА: СКАН
    private static final int MAX_CELLS = 36;
    // package-visible: читает BedTutor3D (3D-рисование мира)
    static final int[] cellX = new int[MAX_CELLS];
    static final int[] cellY = new int[MAX_CELLS];
    static final int[] cellZ = new int[MAX_CELLS];
    static final byte[] cellKind = new byte[MAX_CELLS]; // 0 пол, 1 стены, 2 крыша
    static int cellN = 0;
    static boolean bedFound = false;
    private static double bedLX, bedLY, bedLZ; // центр кровати (для подписи)
    private static int frame = 0;

    private static final int C_FLOOR = 0xFFFFD54F; // жёлтый — пол
    private static final int C_WALL  = 0xFF7CE87C; // зелёный — стены
    private static final int C_ROOF  = 0xFF6FD7FF; // голубой — крыша
    private static final int C_HAVE  = 0x90B9C4D4; // серый — блок уже стоит
    private static final int T = 1;                // толщина контура, px

    /** вызывается из HudRenderer.onHud каждый кадр (render-поток). */
    public static void update(MinecraftClient mc) {
        frame++;
        if (!VertexCore.CONFIG.bedGlow) {
            bedFound = false;
            return;
        }
        if (frame % 15 != 0) return; // скан ~4 раза в секунду, вне кадра почти даром
        scan(mc);
    }

    private static void scan(MinecraftClient mc) {
        bedFound = false;
        cellN = 0;
        try {
            if (mc.player == null || mc.world == null) return;
            var eye = mc.player.getEyePos();
            int px = (int) Math.floor(eye.x), py = (int) Math.floor(eye.y), pz = (int) Math.floor(eye.z);
            int bx = 0, by = 0, bz = 0;
            boolean found = false;
            outer:
            for (int dy = -4; dy <= 2; dy++) {
                for (int dx = -5; dx <= 5; dx++) {
                    for (int dz = -5; dz <= 5; dz++) {
                        var st = mc.world.getBlockState(BlockPos.ofFloored(px + dx, py + dy, pz + dz));
                        if (st.getBlock() instanceof BedBlock) {
                            bx = px + dx; by = py + dy; bz = pz + dz;
                            found = true;
                            break outer;
                        }
                    }
                }
            }
            if (!found) return;
            // вторая половина кровати — сосед по горизонтали
            int x0 = bx, x1 = bx, z0 = bz, z1 = bz;
            int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
            for (int[] d : dirs) {
                var st = mc.world.getBlockState(BlockPos.ofFloored(bx + d[0], by, bz + d[1]));
                if (st.getBlock() instanceof BedBlock) {
                    x0 = Math.min(x0, bx + d[0]); x1 = Math.max(x1, bx + d[0]);
                    z0 = Math.min(z0, bz + d[1]); z1 = Math.max(z1, bz + d[1]);
                }
            }
            buildShell(x0, x1, z0, z1, by);
            bedLX = (x0 + x1 + 1) / 2.0;
            bedLY = by + 1.3;
            bedLZ = (z0 + z1 + 1) / 2.0;
            bedFound = true;
        } catch (Throwable t) {
            HudRenderer.logErr(t);
        }
    }

    /** оболочка защиты вокруг кровати: пол y-1, стены y, крыша y+1. */
    static void buildShell(int x0, int x1, int z0, int z1, int y) {
        cellN = 0;
        for (int x = x0 - 1; x <= x1 + 1; x++) {
            for (int z = z0 - 1; z <= z1 + 1; z++) {
                boolean edge = x == x0 - 1 || x == x1 + 1 || z == z0 - 1 || z == z1 + 1;
                addCell(x, y - 1, z, (byte) 0);
                if (edge) addCell(x, y, z, (byte) 1);
                addCell(x, y + 1, z, (byte) 2);
            }
        }
    }

    private static boolean addCell(int x, int y, int z, byte kind) {
        if (cellN >= MAX_CELLS) return false;
        cellX[cellN] = x; cellY[cellN] = y; cellZ[cellN] = z; cellKind[cellN] = kind;
        cellN++;
        return true;
    }

    // ================================================ ПОДСВЕТКА: ПРОЕКЦИЯ
    public static void render(DrawContext ctx, MinecraftClient mc) {
        if (!VertexCore.CONFIG.bedGlow || !bedFound || cellN == 0) return;
        try {
            if (mc.player == null || mc.world == null) return;
            renderProjection(ctx, mc, !BedTutor3D.working());
        } catch (Throwable t) {
            HudRenderer.logErr(t);
        }
    }

    /** 3D-подсветка рисует кубы сама; 2D-рамки нужны только если 3D не жива. */
    private static void renderProjection(DrawContext ctx, MinecraftClient mc, boolean drawBoxes) {
        try {
            var eye = mc.player.getEyePos();
            double ex = eye.x, ey = eye.y, ez = eye.z;
            double yaw = Math.toRadians(mc.player.getYaw());
            double pitch = Math.toRadians(mc.player.getPitch());
            int fov;
            try {
                Object v = mc.options.getFov().getValue();
                fov = (v instanceof Integer) ? (Integer) v : 70;
            } catch (Throwable t) {
                return;
            }
            double sw = mc.getWindow().getScaledWidth();
            double sh = mc.getWindow().getScaledHeight();
            double focal = (sh / 2.0) / Math.tan(Math.toRadians(fov) / 2.0);

            double cp = Math.cos(pitch), sp = Math.sin(pitch);
            double cy = Math.cos(yaw), sy = Math.sin(yaw);
            // базис камеры: f = вперёд, r = вправо, u = вверх
            double fx = -sy * cp, fy = -sp, fz = cy * cp;
            double rx = -cy * cp, ry = 0.0, rz = -sy * cp;
            double ux = ry * fz - rz * fy, uy = rz * fx - rx * fz, uz = rx * fy - ry * fx;

            TextRenderer tr = mc.textRenderer;
            for (int i = drawBoxes ? 0 : cellN; i < cellN; i++) {
                int bx = cellX[i], by = cellY[i], bz = cellZ[i];
                double dx0 = bx - ex, dy0 = by - ey, dz0 = bz - ez;
                double dist2 = dx0 * dx0 + dy0 * dy0 + dz0 * dz0;
                if (dist2 > 48.0 * 48.0) continue; // дальше 48 блоков не рисуем
                // 8 углов куба -> рамка на экране
                double sx0 = Double.MAX_VALUE, sx1 = -Double.MAX_VALUE;
                double syp0 = Double.MAX_VALUE, syp1 = -Double.MAX_VALUE;
                boolean visible = true;
                for (int c = 0; c < 8 && visible; c++) {
                    double ox = dx0 + ((c & 1) != 0 ? 1 : 0);
                    double oy = dy0 + ((c & 2) != 0 ? 1 : 0);
                    double oz = dz0 + ((c & 4) != 0 ? 1 : 0);
                    double cz = ox * fx + oy * fy + oz * fz;
                    if (cz < 0.15) { visible = false; break; }
                    double cxr = ox * rx + oy * ry + oz * rz;
                    double cyr = ox * ux + oy * uy + oz * uz;
                    double sxp = sw / 2.0 + (cxr / cz) * focal;
                    double syp = sh / 2.0 - (cyr / cz) * focal;
                    if (sxp < sx0) sx0 = sxp;
                    if (sxp > sx1) sx1 = sxp;
                    if (syp < syp0) syp0 = syp;
                    if (syp > syp1) syp1 = syp;
                }
                if (!visible) continue;
                int x1 = (int) Math.floor(sx0), x2 = (int) Math.ceil(sx1);
                int y1 = (int) Math.floor(syp0), y2 = (int) Math.ceil(syp1);
                if (x2 < 0 || y2 < 0 || x1 > sw || y1 > sh) continue;
                int color = switch (cellKind[i]) {
                    case 0 -> C_FLOOR;
                    case 1 -> C_WALL;
                    default -> C_ROOF;
                };
                var st = mc.world.getBlockState(BlockPos.ofFloored(bx, by, bz));
                if (st != null && !st.isAir()) color = C_HAVE; // блок уже стоит
                // рамка из 4 тонких полос (fill — верифицирован в обоих версиях)
                ctx.fill(x1, y1, x2, y1 + T, color);
                ctx.fill(x1, y2 - T, x2, y2, color);
                ctx.fill(x1, y1, x1 + T, y2, color);
                ctx.fill(x2 - T, y1, x2, y2, color);
            }
            // подпись кровати
            double ox = bedLX - ex, oy = bedLY - ey, oz = bedLZ - ez;
            double cz = ox * fx + oy * fy + oz * fz;
            if (cz > 0.15) {
                double cxr = ox * rx + oy * ry + oz * rz;
                double cyr = ox * ux + oy * uy + oz * uz;
                double sxp = sw / 2.0 + (cxr / cz) * focal;
                double syp = sh / 2.0 - (cyr / cz) * focal;
                if (sxp > -40 && sxp < sw + 40 && syp > -20 && syp < sh + 20) {
                    HudRenderer.textC(ctx, tr, "кровать", (int) sxp, (int) syp, C_FLOOR);
                }
            }
        } catch (Throwable t) {
            HudRenderer.logErr(t);
        }
    }

    // ================================================= СМОУК-ХЕЛПЕРЫ
    /** максимум длины строки по всему контенту (для smoke-теста). */
    static int maxLineLen() {
        int m = 0;
        for (String[][] topic : LESSONS) {
            for (String[] lesson : topic) {
                for (String line : lesson) m = Math.max(m, line.length());
            }
        }
        return m;
    }
}
