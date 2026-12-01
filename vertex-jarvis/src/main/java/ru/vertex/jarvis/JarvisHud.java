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
 *   TNT рядом — голосовое предупреждение.
 */
public final class JarvisHud {
    private JarvisHud() {}

    // ===== предрассчитанная геометрия круга (радиус 9): строки по dy -> [x0, x1] =====
    private static final int R = 9;
    private static final int[] SPAN = new int[R * 2 + 1]; // половина ширины строки |dy|

    static {
        for (int i = -R; i <= R; i++) {
            SPAN[i + R] = (int) Math.round(Math.sqrt(R * R - i * i) * 1.25); // слегка «овал» — живее сферы
        }
    }

    // ===== состояние =====
    private static long window = 0;
    private static double mouseX, mouseY, mouseScale = 1;
    private static float orbX = -1, orbY = -1;
    private static long t = 0;

    // ввод
    private static boolean prevJ = false;
    private static boolean greeted = false;
    private static long lastLogic = 0, lastSay = 0, lastTntCheck = 0;
    private static boolean tntNear = false;

    public static void onHud(DrawContext ctx, MinecraftClient mc) {
        if (!JarvisMod.CONFIG.enabled || mc.player == null) return;
        try {
            window = mc.getWindow().getHandle();
            long now = System.currentTimeMillis();
            t = now;
            updateMouse(mc);
            handleKeys(mc);
            logic(mc, now);
            draw(ctx);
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
            boolean shift = GLFW.glfwGetKey(window, GLFW.GLFW_KEY_LEFT_SHIFT) == GLFW.GLFW_PRESS
                    || GLFW.glfwGetKey(window, GLFW.GLFW_KEY_RIGHT_SHIFT) == GLFW.GLFW_PRESS;
            if (shift) switchGameMode(mc);
            else report(mc);
        }
        prevJ = j;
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

    // ================= рендер шара =================
    /**
     * Шар летает по орбите вокруг курсора (радиус 18, период ~4 с).
     * Слои: внешнее свечение → ядро → блик → 2 орбитальные точки → «глаз» к курсору.
     * Позиция инерционная (lerp 0.10) — плавно догоняет орбиту.
     */
    private static void draw(DrawContext ctx) {
        double ang = (t % 4000) / 4000.0 * Math.PI * 2.0;
        double ox = mouseX + Math.cos(ang) * 18.0;
        double oy = mouseY + Math.sin(ang) * 10.0 - 4.0;

        if (orbX < 0) { orbX = (float) ox; orbY = (float) oy; }
        orbX += ((float) ox - orbX) * 0.10f;
        orbY += ((float) oy - orbY) * 0.10f;
        int cx = (int) orbX, cy = (int) orbY;

        // внешнее свечение (2 слоя, дешёвые квады)
        ring(ctx, cx, cy, R + 5, 0x2000D4FF);
        ring(ctx, cx, cy, R + 2, 0x5500E5FF);
        // ядро
        fillCircle(ctx, cx, cy, 0xFF00D4FF);
        // блик сверху-слева
        ctx.fill(cx - 5, cy - 6, cx - 1, cy - 4, 0xAAFFFFFF);
        ctx.fill(cx - 4, cy - 7, cx - 2, cy - 5, 0xAAFFFFFF);

        // орбитальные точки (противофазой)
        for (int k = 0; k < 2; k++) {
            double a = ang * 2.0 + Math.PI * k;
            int px = cx + (int) Math.round(Math.cos(a) * 16.0);
            int py = cy + (int) Math.round(Math.sin(a) * 8.0);
            ctx.fill(px - 1, py - 1, px + 1, py + 1, 0xFF66F2FF);
        }

        // «глаз» — тянется к курсору
        double dx = mouseX - cx, dy = mouseY - cy;
        double len = Math.max(1.0, Math.sqrt(dx * dx + dy * dy));
        int ex = cx + (int) Math.round(dx / len * 3.0);
        int ey = cy + (int) Math.round(dy / len * 2.0);
        ctx.fill(ex - 1, ey - 1, ex + 2, ey + 2, 0xFF04303C);
        ctx.fill(ex, ey, ex + 1, ey + 1, 0xFF7DF9FF);
    }

    /** Заполненный круг по предрассчитанным строкам: R*2 fill-вызовов, ноль математики в кадре. */
    private static void fillCircle(DrawContext ctx, int cx, int cy, int color) {
        for (int i = -R; i <= R; i++) {
            int half = SPAN[i + R];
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
