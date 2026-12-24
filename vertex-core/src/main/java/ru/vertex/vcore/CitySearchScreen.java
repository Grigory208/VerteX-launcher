package ru.vertex.vcore;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.glfw.GLFWCharCallback;

/**
 * 1.0.10 — окно поиска города погоды («Погода (город)» → ЛКМ).
 *
 * Ввод текста БЕЗ переопределения Screen.keyPressed/charTyped: в 1.21.1 и 1.21.11
 * их дескрипторы разные (в 1.21.11 — event-объекты), поэтому версия-иммунно опрашиваем
 * GLFW напрямую (как в VcMenuScreen), а печатные символы получаем собственным
 * GLFW char-callback. При открытии glfwSetCharCallback возвращает ПРЕДЫДУЩИЙ callback
 * (родной обработчик Minecraft) — сохраняем его и восстанавливаем при выходе.
 * Страховка: ensureRestored() вызывается из HUD-кадра — если экран закрыла ваниль (Esc),
 * родной callback всё равно вернётся на следующем кадре.
 *
 * Ноль новых Minecraft-API по сравнению с VcMenuScreen (Screen/DrawContext/fill/текст).
 */
public final class CitySearchScreen extends Screen {
    private static final int W = 210, PAD = 6, HEADER_H = 16, QUERY_H = 14, ROW_H = 12, FOOTER_H = 12;
    private static final int MAX_VISIBLE = 9;

    private static String query = "";
    private static int sel = 0;
    private static GLFWCharCallback savedCb;   // родной char-callback Minecraft
    private static boolean prevUp, prevDown, prevEnter, prevBack, prevLMB;
    private static long backRepeatAt;

    // геометрия последнего кадра — для кликов
    private static int px, py, ph, listTop, listStart;

    public CitySearchScreen() {
        super(Text.literal("VerteX: поиск города"));
        query = "";
        sel = 0;
        try {
            MinecraftClient mc = MinecraftClient.getInstance();
            long win = mc.getWindow().getHandle();
            if (savedCb == null) {
                savedCb = GLFW.glfwSetCharCallback(win, new GLFWCharCallback() {
                    @Override
                    public void invoke(long window, int codepoint) {
                        if (codepoint >= 32 && codepoint != 127) {
                            query = query + (char) codepoint;
                            sel = 0;
                        }
                    }
                });
            }
        } catch (Throwable t) {
            HudRenderer.logErr(t);
        }
    }

    /** Страховка: вернёт родной char-callback, если наш экран уже не активен. */
    static void ensureRestored(MinecraftClient mc) {
        if (savedCb != null && !(mc.currentScreen instanceof CitySearchScreen)) {
            restoreCb(mc);
        }
    }

    private static void restoreCb(MinecraftClient mc) {
        GLFWCharCallback cb = savedCb;
        savedCb = null;
        if (cb != null) {
            try {
                GLFW.glfwSetCharCallback(mc.getWindow().getHandle(), cb);
            } catch (Throwable ignored) {
            }
        }
    }

    private void apply(MinecraftClient mc, int cityIdx) {
        JarvisSettings.setCity(JarvisSettings.city(cityIdx));
        leave(mc);
    }

    private void leave(MinecraftClient mc) {
        restoreCb(mc);
        mc.setScreen(new VcMenuScreen());
    }

    @Override
    public void render(DrawContext ctx, int mx, int my, float delta) {
        try {
            MinecraftClient mc = MinecraftClient.getInstance();
            HudRenderer.updateMouse();
            double mx2 = HudRenderer.mouseX, my2 = HudRenderer.mouseY;
            TextRenderer tr = mc.textRenderer;
            int acc = HudRenderer.accent();
            int sw = mc.getWindow().getScaledWidth();
            int sh = mc.getWindow().getScaledHeight();

            int[] fl = JarvisSettings.filterCities(query);
            if (sel >= fl.length) sel = Math.max(0, fl.length - 1);
            int vis = Math.min(MAX_VISIBLE, Math.max(1, fl.length));

            ph = HEADER_H + QUERY_H + vis * ROW_H + FOOTER_H + 6;
            px = (sw - W) / 2;
            py = (sh - ph) / 2;

            ctx.fill(0, 0, sw, sh, 0x60050A12);
            ctx.fill(px - 1, py - 1, px + W + 1, py + ph + 1, HudRenderer.C_BORDER);
            ctx.fill(px, py, px + W, py + ph, HudRenderer.C_BG);
            ctx.fill(px, py, px + W, py + 2, acc);

            HudRenderer.textC(ctx, tr, "Поиск города", px + W / 2, py + 5, acc);

            // строка запроса с мигающим курсором
            String cursor = (System.currentTimeMillis() % 1000) < 500 ? "_" : " ";
            HudRenderer.textL(ctx, tr, query + cursor, px + PAD, py + HEADER_H, HudRenderer.C_TEXT);
            ctx.fill(px + PAD, py + HEADER_H + 9, px + W - PAD, py + HEADER_H + 9, HudRenderer.C_BORDER);

            listTop = py + HEADER_H + QUERY_H + 2;
            if (fl.length == 0) {
                HudRenderer.textC(ctx, tr, "ничего не нашлось", px + W / 2, listTop + 3, HudRenderer.C_DIM);
            } else {
                listStart = Math.max(0, Math.min(sel - MAX_VISIBLE / 2, fl.length - MAX_VISIBLE));
                int shown = Math.min(MAX_VISIBLE, fl.length - listStart);
                for (int k = 0; k < shown; k++) {
                    int idx = listStart + k;
                    int ry = listTop + k * ROW_H;
                    boolean s = idx == sel;
                    boolean hov = my2 >= ry && my2 < ry + ROW_H - 1 && mx2 >= px + PAD && mx2 < px + W - PAD;
                    if (s) {
                        ctx.fill(px + PAD, ry, px + W - PAD, ry + ROW_H - 1, HudRenderer.C_HOVER);
                        ctx.fill(px + PAD, ry, px + PAD + 1, ry + ROW_H - 1, acc);
                    } else if (hov) {
                        ctx.fill(px + PAD, ry, px + W - PAD, ry + ROW_H - 1, HudRenderer.C_HOVER);
                    }
                    HudRenderer.textL(ctx, tr, JarvisSettings.city(fl[idx]), px + PAD + 4, ry + 2,
                            (s || hov) ? HudRenderer.C_TEXT : HudRenderer.C_DIM);
                }
            }

            HudRenderer.textC(ctx, tr, "пиши название · стрелки — выбрать · Enter/ЛКМ — готово · Esc — отмена",
                    px + W / 2, py + ph - 10, HudRenderer.C_DIM);

            pollInput(mc, fl);
        } catch (Throwable t) {
            HudRenderer.logErr(t);
        }
    }

    private void pollInput(MinecraftClient mc, int[] fl) {
        long win = mc.getWindow().getHandle();
        boolean up = GLFW.glfwGetKey(win, GLFW.GLFW_KEY_UP) == GLFW.GLFW_PRESS;
        boolean down = GLFW.glfwGetKey(win, GLFW.GLFW_KEY_DOWN) == GLFW.GLFW_PRESS;
        boolean enter = GLFW.glfwGetKey(win, GLFW.GLFW_KEY_ENTER) == GLFW.GLFW_PRESS
                || GLFW.glfwGetKey(win, GLFW.GLFW_KEY_KP_ENTER) == GLFW.GLFW_PRESS;
        boolean back = GLFW.glfwGetKey(win, GLFW.GLFW_KEY_BACKSPACE) == GLFW.GLFW_PRESS;
        boolean lmb = GLFW.glfwGetMouseButton(win, GLFW.GLFW_MOUSE_BUTTON_LEFT) == GLFW.GLFW_PRESS;

        if (fl.length > 0) {
            if (up && !prevUp) sel = (sel + fl.length - 1) % fl.length;
            if (down && !prevDown) sel = (sel + 1) % fl.length;
            if (enter && !prevEnter) apply(mc, fl[sel]);
        }
        if (back) {
            long now = System.currentTimeMillis();
            if (!prevBack) {
                delChar();
                backRepeatAt = now + 350; // автоповтор после паузы
            } else if (now >= backRepeatAt) {
                delChar();
                backRepeatAt = now + 90;
            }
        }
        prevUp = up; prevDown = down; prevEnter = enter; prevBack = back;

        if (lmb && !prevLMB) {
            double mx2 = HudRenderer.mouseX, my2 = HudRenderer.mouseY;
            if (fl.length > 0 && mx2 >= px + PAD && mx2 < px + W - PAD
                    && my2 >= listTop && my2 < listTop + Math.min(MAX_VISIBLE, fl.length - listStart) * ROW_H) {
                int k = (int) ((my2 - listTop) / ROW_H);
                apply(mc, fl[listStart + k]);
            }
        }
        prevLMB = lmb;
        // Esc не перехватываем: ваниль сама закроет экран, а ensureRestored (HUD-кадр) вернёт callback.
    }

    private static void delChar() {
        if (!query.isEmpty()) query = query.substring(0, query.length() - 1);
        sel = 0;
    }
}
