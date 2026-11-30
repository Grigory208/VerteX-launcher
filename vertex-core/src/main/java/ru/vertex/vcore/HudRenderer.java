package ru.vertex.vcore;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.resource.language.I18n;
import net.minecraft.entity.effect.StatusEffect;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayDeque;

/**
 * Все лунар-оверлеи + меню VerteX. Живёт на хвосте InGameHud.render.
 *
 * Правила версионной устойчивости (проверено побайтово: client-1.21.1.jar vs
 * client-1.21.11.jar, дескрипторы сведены в intermediary-неймспейс):
 *  - ввод ТОЛЬКО через LWJGL GLFW (glfwGetKey / glfwGetMouseButton / glfwGetCursorPos) — версия-иммунно;
 *  - текст ТОЛЬКО drawCenteredTextWithShadow(TR, Text, int, int, int) — эта перегрузка
 *    совпадает в 1.21.1 и 1.21.11 (drawTextWithShadow сломан: I->V, super.render сломан,
 *    getScaleFactor сломан: D->I — не используем вообще);
 *  - меню — НЕ Screen (Screen.render сломан между версиями), а оверлей прямо в HUD:
 *    рисуем сами, клики/клавиши ловим GLFW-поллингом;
 *  - масштаб мыши = framebufferWidth / scaledWidth (оба метода ()I в обеих версиях);
 *  - каждый оверлей в своём try/catch — поломка одного не роняет HUD.
 */
public final class HudRenderer {
    private static long window = 0;
    private static boolean prevRShift = false;
    private static boolean prevLMB = false;
    private static boolean prevRMB = false;
    private static boolean prevUp = false;
    private static boolean prevDown = false;
    private static boolean prevEnter = false;
    private static final boolean[] prevDigit = new boolean[8];
    private static final ArrayDeque<Long> leftClicks = new ArrayDeque<>();
    private static final ArrayDeque<Long> rightClicks = new ArrayDeque<>();

    // меню-оверлей
    private static boolean menuOpen = false;
    private static int menuSel = 0;
    private static final int MENU_ROWS = 5;
    // кликабельные зоны строк меню в GUI-координатах (пересчитываются каждый кадр)
    private static final int[] rowY = new int[MENU_ROWS];
    private static int panelX = 0, panelY = 0, panelW = 0, panelH = 0;
    private static double mouseX = -1, mouseY = -1, mouseScale = 1;
    private static long lastErrLog = 0;

    // ===== палитра лаунчера VerteX (src/index.css) =====
    private static final int C_BG      = 0xF00A0E16; // #0A0E16 фон лаунчера, почти непрозрачно
    private static final int C_BORDER  = 0xFF243044; // #243044 рамки
    private static final int C_HOVER   = 0xFF1A2433; // подсветка строки
    private static final int C_TEXT    = 0xFFE2E8F0; // #E2E8F0 основной текст
    private static final int C_DIM     = 0xFF8A94A6; // приглушённый
    private static final int C_ACCENT  = 0xFF00E676; // #00E676 акцент лаунчера
    private static final int C_KEY_ON  = 0xFF111827; // активная клавиша: тёмный фон
    private static final int C_KEY_OFF = 0xB00A0E16; // неактивная: стеклянный тёмный

    private HudRenderer() {}

    public static void onHud(DrawContext ctx, MinecraftClient mc) {
        try {
            window = mc.getWindow().getHandle();

            handleMenuKey(mc);
            if (menuOpen) handleMenuInput();
            handleToggleSprint(mc);
            trackClicks();

            if (mc.currentScreen == null && mc.player != null) {
                int y = 6;
                if (VertexCore.CONFIG.keystrokes) {
                    drawKeystrokes(ctx, mc, 6, y);
                    y += 88;
                }
                if (VertexCore.CONFIG.fps) {
                    label(ctx, mc.textRenderer, "FPS: " + mc.getCurrentFps(), 6, y, C_TEXT);
                    y += 12;
                }
                if (VertexCore.CONFIG.coords) {
                    label(ctx, mc.textRenderer, String.format("XYZ: %.0f / %.0f / %.0f",
                            mc.player.getX(), mc.player.getY(), mc.player.getZ()), 6, y, C_TEXT);
                    y += 12;
                }
                if (VertexCore.CONFIG.effects) {
                    y = drawEffects(ctx, mc, 6, y);
                }
            }

            if (menuOpen) drawMenu(ctx, mc);
        } catch (Throwable t) {
            logErr(t);
        }
    }

    private static void logErr(Throwable t) {
        long now = System.currentTimeMillis();
        if (now - lastErrLog > 10_000) {
            lastErrLog = now;
            VertexCore.LOGGER.warn("[vcore] HUD пропущен: {}", t.toString());
        }
    }

    // ===== мышь (GUI-координаты) =====
    private static void updateMouse() {
        try {
            MinecraftClient mc = MinecraftClient.getInstance();
            int fbW = mc.getWindow().getWidth();
            int scW = mc.getWindow().getScaledWidth();
            if (fbW > 0 && scW > 0) mouseScale = (double) fbW / (double) scW;
            double[] xs = new double[1], ys = new double[1];
            GLFW.glfwGetCursorPos(window, xs, ys);
            mouseX = xs[0] / mouseScale;
            mouseY = ys[0] / mouseScale;
        } catch (Throwable t) {
            logErr(t);
        }
    }

    // ===== меню (правый Shift) =====
    private static void handleMenuKey(MinecraftClient mc) {
        boolean now = GLFW.glfwGetKey(window, GLFW.GLFW_KEY_RIGHT_SHIFT) == GLFW.GLFW_PRESS;
        if (now && !prevRShift) {
            menuOpen = !menuOpen;
            menuSel = 0;
            updateMouse();
        }
        prevRShift = now;
    }

    private static boolean[] rowFlags() {
        return new boolean[]{
                VertexCore.CONFIG.fps,
                VertexCore.CONFIG.coords,
                VertexCore.CONFIG.keystrokes,
                VertexCore.CONFIG.effects,
                VertexCore.CONFIG.toggleSprint
        };
    }

    private static void setRowFlag(int row, boolean v) {
        switch (row) {
            case 0 -> VertexCore.CONFIG.fps = v;
            case 1 -> VertexCore.CONFIG.coords = v;
            case 2 -> VertexCore.CONFIG.keystrokes = v;
            case 3 -> VertexCore.CONFIG.effects = v;
            case 4 -> VertexCore.CONFIG.toggleSprint = v;
        }
        VertexCore.CONFIG.save();
    }

    private static void handleMenuInput() {
        try {
            updateMouse();

            boolean up = GLFW.glfwGetKey(window, GLFW.GLFW_KEY_UP) == GLFW.GLFW_PRESS;
            boolean down = GLFW.glfwGetKey(window, GLFW.GLFW_KEY_DOWN) == GLFW.GLFW_PRESS;
            boolean enter = GLFW.glfwGetKey(window, GLFW.GLFW_KEY_ENTER) == GLFW.GLFW_PRESS
                    || GLFW.glfwGetKey(window, GLFW.GLFW_KEY_KP_ENTER) == GLFW.GLFW_PRESS;
            if (up && !prevUp) menuSel = (menuSel + MENU_ROWS - 1) % MENU_ROWS;
            if (down && !prevDown) menuSel = (menuSel + 1) % MENU_ROWS;
            if (enter && !prevEnter) setRowFlag(menuSel, !rowFlags()[menuSel]);
            prevUp = up; prevDown = down; prevEnter = enter;

            // цифры 1..5 — прямой тумблер
            for (int i = 0; i < MENU_ROWS; i++) {
                boolean d = GLFW.glfwGetKey(window, GLFW.GLFW_KEY_1 + i) == GLFW.GLFW_PRESS;
                if (d && !prevDigit[i]) setRowFlag(i, !rowFlags()[i]);
                prevDigit[i] = d;
            }

            // клик по строке
            boolean l = GLFW.glfwGetMouseButton(window, GLFW.GLFW_MOUSE_BUTTON_LEFT) == GLFW.GLFW_PRESS;
            if (l && !prevLMB) {
                for (int i = 0; i < MENU_ROWS; i++) {
                    if (rowY[i] != 0 && mouseY >= rowY[i] && mouseY < rowY[i] + 14
                            && mouseX >= panelX && mouseX < panelX + panelW) {
                        menuSel = i;
                        setRowFlag(i, !rowFlags()[i]);
                        break;
                    }
                }
            }
        } catch (Throwable t) {
            logErr(t);
        }
    }

    private static void drawMenu(DrawContext ctx, MinecraftClient mc) {
        try {
            TextRenderer tr = mc.textRenderer;

            panelW = 190;
            int headerH = 22, rowH = 14;
            panelH = headerH + MENU_ROWS * rowH + 18;
            panelX = (mc.getWindow().getScaledWidth() - panelW) / 2;
            panelY = (mc.getWindow().getScaledHeight() - panelH) / 2;

            // панель + рамка (стиль glass-панелей лаунчера)
            ctx.fill(panelX - 1, panelY - 1, panelX + panelW + 1, panelY + panelH + 1, C_BORDER);
            ctx.fill(panelX, panelY, panelX + panelW, panelY + panelH, C_BG);
            ctx.fill(panelX, panelY, panelX + panelW, panelY + 2, C_ACCENT);

            // заголовок
            textC(ctx, tr, "VerteX", panelX + panelW / 2, panelY + 7, C_ACCENT);

            String[] names = {"FPS", "Координаты", "Клавиши + CPS", "Эффекты зелий", "Всегда бег"};
            boolean[] flags = rowFlags();

            int y = panelY + headerH;
            for (int i = 0; i < MENU_ROWS; i++) {
                rowY[i] = y;
                boolean hovered = mouseY >= y && mouseY < y + rowH && mouseX >= panelX && mouseX < panelX + panelW;
                if (i == menuSel || hovered) {
                    ctx.fill(panelX + 2, y, panelX + panelW - 2, y + rowH - 1, C_HOVER);
                }
                int nameColor = (i == menuSel || hovered) ? C_TEXT : C_DIM;
                textL(ctx, tr, names[i], panelX + 8, y + 3, nameColor);
                String st = flags[i] ? "ВКЛ" : "ВЫКЛ";
                textR(ctx, tr, st, panelX + panelW - 8, y + 3, flags[i] ? C_ACCENT : 0xFF5A6472);
                y += rowH;
            }

            // футер
            textC(ctx, tr, "RShift — закрыть · клик/Enter — переключить",
                    panelX + panelW / 2, panelY + panelH - 12, C_DIM);
        } catch (Throwable t) {
            logErr(t);
        }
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
        key(ctx, mc.textRenderer, x + cell + gap, y, cell, cell, "W", w);
        // A S D
        key(ctx, mc.textRenderer, x, y + cell + gap, cell, cell, "A", a);
        key(ctx, mc.textRenderer, x + cell + gap, y + cell + gap, cell, cell, "S", s);
        key(ctx, mc.textRenderer, x + (cell + gap) * 2, y + cell + gap, cell, cell, "D", d);
        // мышь: две широкие кнопки с CPS
        int mw = (cell * 3 + gap * 2 - gap) / 2;
        key(ctx, mc.textRenderer, x, y + (cell + gap) * 2, mw, cell, "ЛКМ " + cps(leftClicks), prevLMB);
        key(ctx, mc.textRenderer, x + mw + gap, y + (cell + gap) * 2, mw, cell, "ПКМ " + cps(rightClicks), prevRMB);
        // пробел
        key(ctx, mc.textRenderer, x, y + (cell + gap) * 3, cell * 3 + gap * 2, cell, "ПРОБЕЛ", space);
    }

    private static void key(DrawContext ctx, TextRenderer tr, int x, int yy, int w, int h, String text, boolean on) {
        ctx.fill(x - 1, yy - 1, x + w + 1, yy + h + 1, C_BORDER);
        ctx.fill(x, yy, x + w, yy + h, on ? C_KEY_ON : C_KEY_OFF);
        int color = on ? C_ACCENT : C_DIM;
        textC(ctx, tr, text, x + w / 2, yy + (h - 8) / 2, color);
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
                    time = " ∞";
                } else {
                    int sec = e.getDuration() / 20;
                    time = String.format(" %d:%02d", sec / 60, sec % 60);
                }
            } catch (Throwable t) {
                time = "";
            }
            label(ctx, mc.textRenderer, name + ampStr + time, x, y, C_ACCENT);
            y += 12;
        }
        return y;
    }

    // ===== текстовые примитивы =====

    /** центрируем в точку cx (версия-иммунная замена drawTextWithShadow) */
    private static void textC(DrawContext ctx, TextRenderer tr, String s, int cx, int y, int color) {
        ctx.drawCenteredTextWithShadow(tr, Text.literal(s), cx, y, color);
    }

    /** «левое» выравнивание: рисуем центрированным в left + width/2 */
    private static void textL(DrawContext ctx, TextRenderer tr, String s, int left, int y, int color) {
        textC(ctx, tr, s, left + tr.getWidth(s) / 2, y, color);
    }

    /** «правое» выравнивание */
    private static void textR(DrawContext ctx, TextRenderer tr, String s, int right, int y, int color) {
        textC(ctx, tr, s, right - tr.getWidth(s) / 2, y, color);
    }

    private static void label(DrawContext ctx, TextRenderer tr, String text, int x, int y, int color) {
        // подложка для читаемости поверх мира
        ctx.fill(x - 3, y - 3, x + tr.getWidth(text) + 3, y + 11, C_KEY_OFF);
        textL(ctx, tr, text, x, y, color);
    }

    private static String roman(int n) {
        String[] r = {"I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X"};
        return n >= 1 && n <= r.length ? r[n - 1] : String.valueOf(n);
    }
}
