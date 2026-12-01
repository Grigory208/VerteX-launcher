package ru.vertex.vcore;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

/**
 * Меню модулей — настоящий Screen (как в CM-клиенте): курсор свободен,
 * игра не получает клики (не бьёшь мобов и не копаешь, пока переключаешь).
 *
 * Совместимость версий: super.render НЕ вызываем (рендерим всё сами через
 * DrawContext-примитивы, стабильные в 1.21.1 и 1.21.11). Методы ввода Screen
 * (mouseClicked/keyPressed) НЕ переопределяем — в 1.21.11 их дескрипторы
 * переписаны на event-объекты. Ввод опрашиваем напрямую через GLFW.
 */
public final class VcMenuScreen extends Screen {
    // компактная геометрия, как в CM
    private static final int COLS = 2, ROW_H = 13, CELL_W = 112, PAD = 6, COL_GAP = 6, HEADER_H = 18, FOOTER_H = 13;

    // геометрия последнего кадра — нужна HudRenderer.insideMenu (исключение drag по панели меню)
    private static int panelX, panelY, panelW, panelH;

    private static int menuSel = 0;
    private static boolean prevUp, prevDown, prevLeft, prevRight, prevEnter, prevRShift, prevLMB;

    public VcMenuScreen() {
        super(Text.literal("VerteX HUD"));
    }

    /** курсор внутри панели меню (для HudRenderer: не начинать drag поверх меню). */
    static boolean isInsideMenuPanel(double mx, double my) {
        return mx >= panelX && mx < panelX + panelW && my >= panelY && my < panelY + panelH;
    }

    @Override
    public void render(DrawContext ctx, int mx, int my, float delta) {
        // super.render не вызываем — фон рисуем сами (fill по всему экрану)
        try {
            MinecraftClient mc = MinecraftClient.getInstance();
            HudRenderer.updateMouse();
            double mouseX = HudRenderer.mouseX, mouseY = HudRenderer.mouseY;
            TextRenderer tr = mc.textRenderer;
            int n = Config.IDS.length;
            int rows = (n + COLS - 1) / COLS;

            panelW = PAD + CELL_W + COL_GAP + CELL_W + PAD;
            panelH = HEADER_H + rows * ROW_H + FOOTER_H + 4;
            int sw = mc.getWindow().getScaledWidth();
            int sh = mc.getWindow().getScaledHeight();
            panelX = (sw - panelW) / 2;
            panelY = (sh - panelH) / 2;

            ctx.fill(0, 0, sw, sh, 0x40050A12);
            ctx.fill(panelX - 1, panelY - 1, panelX + panelW + 1, panelY + panelH + 1, HudRenderer.C_BORDER);
            ctx.fill(panelX, panelY, panelX + panelW, panelY + panelH, HudRenderer.C_BG);
            ctx.fill(panelX, panelY, panelX + panelW, panelY + 2, HudRenderer.C_ACCENT);

            HudRenderer.textC(ctx, tr, "VerteX HUD", panelX + panelW / 2, panelY + 6, HudRenderer.C_ACCENT);

            for (int i = 0; i < n; i++) {
                int col = i / rows, row = i % rows;
                int cx = panelX + PAD + col * (CELL_W + COL_GAP);
                int cy = panelY + HEADER_H + row * ROW_H;
                boolean sel = i == menuSel;
                boolean hovered = mouseY >= cy && mouseY < cy + ROW_H - 1
                        && mouseX >= cx && mouseX < cx + CELL_W;
                if (sel || hovered) ctx.fill(cx, cy, cx + CELL_W, cy + ROW_H - 1, HudRenderer.C_HOVER);
                boolean v = VertexCore.CONFIG.get(Config.IDS[i]);
                HudRenderer.textL(ctx, tr, HudRenderer.menuLabel(i), cx + 5, cy + 3,
                        (sel || hovered) ? HudRenderer.C_TEXT : HudRenderer.C_DIM);
                String st = v ? "ВКЛ" : "ВЫКЛ";
                HudRenderer.textR(ctx, tr, st, cx + CELL_W - 5, cy + 3, v ? HudRenderer.C_ACCENT : 0xFF5A6472);
            }

            HudRenderer.textC(ctx, tr, "ЛКМ — вкл/выкл · Esc/правый Shift — закрыть · панели можно тащить мышкой",
                    panelX + panelW / 2, panelY + panelH - 10, HudRenderer.C_DIM);

            pollInput(mc);
        } catch (Throwable t) {
            HudRenderer.logErr(t);
        }
    }

    private void pollInput(MinecraftClient mc) {
        long win = mc.getWindow().getHandle();
        int n = Config.IDS.length;
        int rows = (n + COLS - 1) / COLS;

        boolean up = GLFW.glfwGetKey(win, GLFW.GLFW_KEY_UP) == GLFW.GLFW_PRESS;
        boolean down = GLFW.glfwGetKey(win, GLFW.GLFW_KEY_DOWN) == GLFW.GLFW_PRESS;
        boolean left = GLFW.glfwGetKey(win, GLFW.GLFW_KEY_LEFT) == GLFW.GLFW_PRESS;
        boolean right = GLFW.glfwGetKey(win, GLFW.GLFW_KEY_RIGHT) == GLFW.GLFW_PRESS;
        boolean enter = GLFW.glfwGetKey(win, GLFW.GLFW_KEY_ENTER) == GLFW.GLFW_PRESS
                || GLFW.glfwGetKey(win, GLFW.GLFW_KEY_KP_ENTER) == GLFW.GLFW_PRESS;
        if (up && !prevUp) menuSel = (menuSel + n - 1) % n;
        if (down && !prevDown) menuSel = (menuSel + 1) % n;
        if (left && !prevLeft) menuSel = (menuSel + n - rows) % n;
        if (right && !prevRight) menuSel = (menuSel + rows) % n;
        if (enter && !prevEnter) HudRenderer.toggle(menuSel);
        prevUp = up; prevDown = down; prevLeft = left; prevRight = right; prevEnter = enter;

        boolean l = GLFW.glfwGetMouseButton(win, GLFW.GLFW_MOUSE_BUTTON_LEFT) == GLFW.GLFW_PRESS;
        if (l && !prevLMB) {
            double mx = HudRenderer.mouseX, my = HudRenderer.mouseY;
            for (int i = 0; i < n; i++) {
                int cx = panelX + PAD + (i / rows) * (CELL_W + COL_GAP);
                int cy = panelY + HEADER_H + (i % rows) * ROW_H;
                if (mx >= cx && mx < cx + CELL_W && my >= cy && my < cy + ROW_H) {
                    menuSel = i;
                    HudRenderer.toggle(i);
                    break;
                }
            }
        }
        prevLMB = l;

        boolean rs = GLFW.glfwGetKey(win, GLFW.GLFW_KEY_RIGHT_SHIFT) == GLFW.GLFW_PRESS;
        if (rs && !prevRShift) mc.setScreen(null);
        prevRShift = rs;
    }
}
