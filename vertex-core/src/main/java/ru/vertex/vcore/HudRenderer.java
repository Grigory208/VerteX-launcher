package ru.vertex.vcore;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.resource.language.I18n;
import net.minecraft.entity.effect.StatusEffect;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayDeque;

/**
 * Все лунар-оверлеи. Живёт на хвосте InGameHud.render.
 *
 * Правила версионной устойчивости (проверено по yarn 1.21.1 и 1.21.11):
 *  - ввод НЕ через миксины Keyboard/Mouse (их сигнатуры сломались в 1.21.11),
 *    а через LWJGL GLFW: glfwGetKey / glfwGetMouseButton — версия-имунно;
 *  - текст рисуется ТОЛЬКО Text-перегрузками drawTextWithShadow/drawCenteredTextWithShadow
 *    (String-перегрузка сменила возвращаемый тип I→V в 1.21.11);
 *  - каждый оверлей в своём try/catch — поломка одного не роняет HUD.
 */
public final class HudRenderer {
    private static long window = 0;
    private static boolean prevRShift = false;
    private static boolean prevLMB = false;
    private static boolean prevRMB = false;
    private static final ArrayDeque<Long> leftClicks = new ArrayDeque<>();
    private static final ArrayDeque<Long> rightClicks = new ArrayDeque<>();
    private static long lastErrLog = 0;

    private static final int PANEL = 0x90000000;
    private static final int KEY_ON_BG = 0xE0FFFFFF;
    private static final int KEY_ON_FG = 0xFF1B1B1B;
    private static final int KEY_OFF_BG = 0x90000000;
    private static final int KEY_OFF_FG = 0xFFE8E8E8;
    private static final int TEXT = 0xFFFFFFFF;
    private static final int ACCENT = 0xFF7DD3FC;

    private HudRenderer() {}

    public static void onHud(DrawContext ctx, MinecraftClient mc) {
        try {
            window = mc.getWindow().getHandle();

            handleMenuKey(mc);
            handleToggleSprint(mc);
            trackClicks();

            int y = 6;
            if (VertexCore.CONFIG.keystrokes) {
                drawKeystrokes(ctx, mc, 6, y);
                y += 84;
            }
            if (VertexCore.CONFIG.fps) {
                label(ctx, mc, "FPS: " + MinecraftClient.getCurrentFps(), 6, y, TEXT);
                y += 12;
            }
            if (VertexCore.CONFIG.coords && mc.player != null) {
                label(ctx, mc, String.format("XYZ: %.0f / %.0f / %.0f",
                        mc.player.getX(), mc.player.getY(), mc.player.getZ()), 6, y, TEXT);
                y += 12;
            }
            if (VertexCore.CONFIG.effects && mc.player != null) {
                y = drawEffects(ctx, mc, 6, y);
            }
        } catch (Throwable t) {
            long now = System.currentTimeMillis();
            if (now - lastErrLog > 10_000) {
                lastErrLog = now;
                VertexCore.LOGGER.warn("[vcore] HUD пропущен: {}", t.toString());
            }
        }
    }

    // ===== меню (правый Shift) =====
    private static void handleMenuKey(MinecraftClient mc) {
        boolean now = GLFW.glfwGetKey(window, GLFW.GLFW_KEY_RIGHT_SHIFT) == GLFW.GLFW_PRESS;
        if (now && !prevRShift && mc.currentScreen == null && mc.player != null) {
            mc.setScreen(new VcMenuScreen());
        }
        prevRShift = now;
    }

    // ===== ToggleSprint =====
    private static void handleToggleSprint(MinecraftClient mc) {
        if (!VertexCore.CONFIG.toggleSprint || mc.player == null || mc.currentScreen != null) return;
        try {
            boolean forward = GLFW.glfwGetKey(window, GLFW.GLFW_KEY_W) == GLFW.GLFW_PRESS;
            if (forward && !mc.player.isSneaking() && !mc.player.isSprinting()) {
                mc.player.setSprinting(true);
            }
        } catch (Throwable ignored) {
        }
    }

    // ===== CPS: отслеживание кликов по фронту кнопки =====
    private static void trackClicks() {
        long now = System.currentTimeMillis();
        boolean l = GLFW.glfwGetMouseButton(window, GLFW.GLFW_MOUSE_BUTTON_LEFT) == GLFW.GLFW_PRESS;
        boolean r = GLFW.glfwGetMouseButton(window, GLFW.GLFW_MOUSE_BUTTON_RIGHT) == GLFW.GLFW_PRESS;
        if (l && !prevLMB) leftClicks.addLast(now);
        if (r && !prevRMB) rightClicks.addLast(now);
        prevLMB = l;
        prevRMB = r;
        while (!leftClicks.isEmpty() && now - leftClicks.peekFirst() > 1000) leftClicks.pollFirst();
        while (!rightClicks.isEmpty() && now - rightClicks.peekFirst() > 1000) rightClicks.pollFirst();
    }

    private static int cps(ArrayDeque<Long> q) {
        return q.size();
    }

    // ===== оверлеи =====
    private static void drawKeystrokes(DrawContext ctx, MinecraftClient mc, int x, int y) {
        boolean w = GLFW.glfwGetKey(window, GLFW.GLFW_KEY_W) == GLFW.GLFW_PRESS;
        boolean a = GLFW.glfwGetKey(window, GLFW.GLFW_KEY_A) == GLFW.GLFW_PRESS;
        boolean s = GLFW.glfwGetKey(window, GLFW.GLFW_KEY_S) == GLFW.GLFW_PRESS;
        boolean d = GLFW.glfwGetKey(window, GLFW.GLFW_KEY_D) == GLFW.GLFW_PRESS;
        boolean space = GLFW.glfwGetKey(window, GLFW.GLFW_KEY_SPACE) == GLFW.GLFW_PRESS;

        int cell = 22, gap = 2;
        // W
        key(ctx, mc, x + cell + gap, y, cell, cell, "W", w);
        // A S D
        key(ctx, mc, x, y + cell + gap, cell, cell, "A", a);
        key(ctx, mc, x + cell + gap, y + cell + gap, cell, cell, "S", s);
        key(ctx, mc, x + (cell + gap) * 2, y + cell + gap, cell, cell, "D", d);
        // мышь: две широкие кнопки с CPS
        int mw = (cell * 3 + gap * 2 - gap) / 2;
        key(ctx, mc, x, y + (cell + gap) * 2, mw, cell, "ЛКМ " + cps(leftClicks), prevLMB);
        key(ctx, mc, x + mw + gap, y + (cell + gap) * 2, mw, cell, "ПКМ " + cps(rightClicks), prevRMB);
        // пробел
        key(ctx, mc, x, y + (cell + gap) * 3, cell * 3 + gap * 2, cell, "ПРОБЕЛ", space);
    }

    private static void key(DrawContext ctx, MinecraftClient mc, int x, int yy, int w, int h, String text, boolean on) {
        ctx.fill(x, yy, x + w, yy + h, on ? KEY_ON_BG : KEY_OFF_BG);
        int tw = mc.textRenderer.getWidth(text);
        ctx.drawTextWithShadow(mc.textRenderer, Text.literal(text),
                x + (w - tw) / 2, yy + (h - 8) / 2, on ? KEY_ON_FG : KEY_OFF_FG);
    }

    private static int drawEffects(DrawContext ctx, MinecraftClient mc, int x, int y) {
        for (StatusEffectInstance e : mc.player.getStatusEffects()) {
            String name;
            try {
                StatusEffect eff = (StatusEffect) e.getEffectType().value();
                name = I18n.translate(eff.getTranslationKey());
            } catch (Throwable t) {
                name = "?";
            }
            int amp = e.getAmplifier();
            String ampStr = amp > 0 ? " " + roman(amp + 1) : "";
            String time;
            try {
                if (e.isInfinite()) {
                    time = " \u221E";
                } else {
                    int sec = e.getDuration() / 20;
                    time = String.format(" %d:%02d", sec / 60, sec % 60);
                }
            } catch (Throwable t) {
                time = "";
            }
            label(ctx, mc, name + ampStr + time, x, y, ACCENT);
            y += 12;
        }
        return y;
    }

    private static void label(DrawContext ctx, MinecraftClient mc, String text, int x, int y, int color) {
        // подложка для читаемости поверх мира
        ctx.fill(x - 2, y - 2, x + mc.textRenderer.getWidth(text) + 2, y + 10, PANEL);
        ctx.drawTextWithShadow(mc.textRenderer, Text.literal(text), x, y, color);
    }

    private static String roman(int n) {
        String[] r = {"I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X"};
        return n >= 1 && n <= r.length ? r[n - 1] : String.valueOf(n);
    }
}
