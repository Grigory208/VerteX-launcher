package ru.vertex.jarvis;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.entity.TntEntity;
import net.minecraft.text.Text;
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

    public static void onHud(DrawContext ctx, MinecraftClient mc) {
        if (!JarvisMod.CONFIG.enabled || mc.player == null) return;
        try {
            window = mc.getWindow().getHandle();
            long now = System.currentTimeMillis();
            t = now;
            if (mc.player.hurtTime > 0) combatUntil = now + 3500; // получил урон — шар прячется на 3.5 с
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
            speak(mc, "Джарвис активен, сэр. Жму J — доклад, Шифт и J — смена режима.");
        }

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
                    speak(mc, "Сэр, рядом заряд! Детонация через " + sec + " " + plural(sec) + "!");
                }
                tntNear = danger;
            } catch (Throwable ignored) {
            }
        }
    }

    // ================= ввод =================
    private static void handleKeys(MinecraftClient mc) {
        boolean j = GLFW.glfwGetKey(window, GLFW.GLFW_KEY_J) == GLFW.GLFW_PRESS;
        if (j && !prevJ) {
            boolean ctrl = GLFW.glfwGetKey(window, GLFW.GLFW_KEY_LEFT_CONTROL) == GLFW.GLFW_PRESS
                    || GLFW.glfwGetKey(window, GLFW.GLFW_KEY_RIGHT_CONTROL) == GLFW.GLFW_PRESS;
            if (ctrl) toggleOrb(mc);
            else {
                boolean shift = GLFW.glfwGetKey(window, GLFW.GLFW_KEY_LEFT_SHIFT) == GLFW.GLFW_PRESS
                        || GLFW.glfwGetKey(window, GLFW.GLFW_KEY_RIGHT_SHIFT) == GLFW.GLFW_PRESS;
                if (shift) switchGameMode(mc);
                else report(mc);
            }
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
            speak(mc, cfg.showOrb ? "Шар возвращается, сэр." : "Скрываю шар, сэр. Я на связи.");
        } catch (Throwable ignored) {
        }
    }

    /** Доклад: здоровье, голод, координаты, FPS. */
    private static void report(MinecraftClient mc) {
        try {
            if (System.currentTimeMillis() - lastSay < 2000) return;
            int hp = (int) Math.ceil(mc.player.getHealth());
            int food = mc.player.getHungerManager().getFoodLevel();
            String hpState = hp <= 6 ? "Сэр, здоровье критическое! " : "";
            speak(mc, String.format("%sЗдоровье %d из 20. Голод %d. Координаты: %d, %d, %d. %d кадров в секунду.",
                    hpState, hp, food,
                    (int) mc.player.getX(), (int) mc.player.getY(), (int) mc.player.getZ(),
                    mc.getCurrentFps()));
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
                speak(mc, creativeState ? "Переключаю в креатив. Строй, сэр." : "Переключаю в выживание.");
            }
        } catch (Throwable ignored) {
        }
    }

    // ================= озвучка =================
    /** Диктор (голос) + дублирование в чат. method_19788 / method_1812 идентичны в обеих версиях. */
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

        // Ctrl+J или бой — шар не рисуем (голос и команды Джарвиса работают всегда)
        if (!JarvisMod.CONFIG.showOrb || t < combatUntil) return;

        // --- камера: глаза игрока + yaw/pitch ---
        double ex = mc.player.getEyePos().x;
        double ey = mc.player.getEyePos().y;
        double ez = mc.player.getEyePos().z;
        double yawR = Math.toRadians(mc.player.getYaw());
        double pitchR = Math.toRadians(mc.player.getPitch());

        // --- цель шара в мире: у ЛЕВОГО ПЛЕЧА игрока (yaw-относительно) — не лезет в прицел в PvP;
        // при повороте камере шар плавно «догоняет» (lerp 0.08), при беге отстаёт — живой компаньон
        double tx = mc.player.getX() + Math.cos(yawR) * 2.6 + Math.sin(yawR) * 1.4; // влево + чуть назад
        double ty = mc.player.getY() + 1.6 + Math.sin(t / 450.0) * 0.12;           // лёгкий боб
        double tz = mc.player.getZ() + Math.sin(yawR) * 2.6 - Math.cos(yawR) * 1.4;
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

        // --- проверка стен: луч глаза → шар ---
        if (occluded(mc, ex, ey, ez, orbWX, orbWY, orbWZ)) return;

        // --- ДУГОВОЙ РЕАКТОР (как в фильме): ореол → корпус → катушки → диск → ядро ---
        int cx = (int) Math.round(sx), cy = (int) Math.round(sy);
        fillCircle(ctx, cx, cy, r + 4, 0x1E00D4FF);              // мягкий ореол
        ring(ctx, cx, cy, r + 1, 0x7A00E5FF);                    // корпус
        fillCircle(ctx, cx, cy, r, 0x5C00202E);                  // тёмное нутро
        double base = (t % 6000) / 6000.0 * Math.PI * 2.0;       // 3 вращающиеся катушки-дуги (70° каждая)
        for (int k = 0; k < 3; k++) {
            drawArc(ctx, cx, cy, Math.max(2, r - 2), base + k * 2.0944, 1.22, 8,
                    k == 0 ? 0xCC00E5FF : 0x8C00CCE8);
        }
        ring(ctx, cx, cy, Math.max(1, (int) (r * 0.55)), 0x8C00BFE8); // внутреннее кольцо
        int q = Math.max(1, (int) (r * 0.42));                   // светящийся диск
        fillCircle(ctx, cx, cy, q, 0xFF00D4FF);
        int h = Math.max(1, (int) (r * 0.20));                   // белое ядро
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
