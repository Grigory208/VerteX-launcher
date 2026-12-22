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
 * Три вкладки: «Модули» (тумблеры), «Вид» (масштаб/цвет/сброс) и «Перемещ.» —
 * режим редактирования: панели рисуются ПОВЕРХ меню и таскаются мышкой (как в CM).
 * На остальных вкладках drag выключен — панели не мерцают и не прыгают.
 *
 * Совместимость версий: super.render НЕ вызываем (рендерим всё сами через
 * DrawContext-примитивы, стабильные в 1.21.1 и 1.21.11). Методы ввода Screen
 * (mouseClicked/keyPressed) НЕ переопределяем — в 1.21.11 их дескрипторы
 * переписаны на event-объекты. Ввод опрашиваем напрямую через GLFW.
 */
public final class VcMenuScreen extends Screen {
    // компактная геометрия, как в CM
    private static final int COLS = 2, ROW_H = 13, CELL_W = 112, PAD = 6, COL_GAP = 6, HEADER_H = 18, FOOTER_H = 13;
    private static final int TAB_H = 13, CTRL_H = 13;

    // геометрия панели последнего кадра — нужна HudRenderer.insideMenu (исключение drag по панели меню)
    private static int panelX, panelY, panelW, panelH;

    private static int menuTab = 0; // 0 = Модули, 1 = Вид, 2 = Перемещ., 3 = Джарвис (только если VertexJarvis есть)
    private static int menuSel = 0;
    private static int viewSel = 0; // выбранный виджет во вкладке «Вид»
    private static int jvSel = 0;   // выбранная строка настроек во вкладке «Джарвис» (1.0.8)
    private static boolean prevUp, prevDown, prevLeft, prevRight, prevEnter, prevRShift, prevTab, prevLMB, prevMinus, prevPlus;

    // зоны клика последнего кадра (вкладка «Вид»)
    private static int[] ctrlMinus, ctrlPlus, ctrlReset, ctrlScale, swatches;
    private static int swatchW, swatchH, swatchN;

    public VcMenuScreen() {
        super(Text.literal("VerteX HUD"));
        // 1.0.8: свежий срез vertex-jarvis.json при каждом открытии меню
        if (JarvisSettings.available()) JarvisSettings.reload();
    }

    /** курсор внутри панели меню (для HudRenderer: не начинать drag поверх меню). */
    static boolean isInsideMenuPanel(double mx, double my) {
        return mx >= panelX && mx < panelX + panelW && my >= panelY && my < panelY + panelH;
    }

    /** режим редактирования активен? (для HudRenderer.onHud) */
    static boolean isEditTab() {
        return menuTab == 2;
    }

    @Override
    public void render(DrawContext ctx, int mx, int my, float delta) {
        // super.render не вызываем — фон рисуем сами (fill по всему экрану)
        try {
            MinecraftClient mc = MinecraftClient.getInstance();
            // рисуем игровой слой ДО меню: если HUD не рисуется за Screen в этой версии —
            // рендерим сами (панели видны и их можно тащить); если рисуется — дедупликация пропустит
            // Режим редактирования: drag и обводка панелей активны ТОЛЬКО на вкладке «Перемещ.» —
            // на остальных вкладках панели рисуются один раз за кадр в onHud (за меню, без мерцания).
            HudRenderer.menuOpen = menuTab == 2;
            HudRenderer.updateMouse();
            double mouseX = HudRenderer.mouseX, mouseY = HudRenderer.mouseY;
            TextRenderer tr = mc.textRenderer;
            int acc = HudRenderer.accent();
            int sw = mc.getWindow().getScaledWidth();
            int sh = mc.getWindow().getScaledHeight();

            boolean view = menuTab == 1;
            boolean edit = menuTab == 2;
            boolean jv = JarvisSettings.available();
            boolean jvTab = jv && menuTab == 3;
            int listN = view ? Config.VIEW_IDS.length : (edit ? 0 : (jvTab ? JarvisSettings.ROWS : Config.IDS.length));
            int rows = Math.max(1, (listN + COLS - 1) / COLS);

            panelW = PAD + CELL_W + COL_GAP + CELL_W + PAD;
            panelH = HEADER_H + TAB_H + (edit ? 0 : rows * ROW_H) + (view ? CTRL_H * 2 + 4 : 0) + FOOTER_H + 4;
            panelX = (sw - panelW) / 2;
            panelY = (sh - panelH) / 2;

            ctx.fill(0, 0, sw, sh, 0x40050A12);
            ctx.fill(panelX - 1, panelY - 1, panelX + panelW + 1, panelY + panelH + 1, HudRenderer.C_BORDER);
            ctx.fill(panelX, panelY, panelX + panelW, panelY + panelH, HudRenderer.C_BG);
            ctx.fill(panelX, panelY, panelX + panelW, panelY + 2, acc);

            HudRenderer.textC(ctx, tr, "VerteX HUD", panelX + panelW / 2, panelY + 6, acc);

            // вкладки: Модули / Вид / Перемещ. / Джарвис (если VertexJarvis есть)
            int tabY = panelY + HEADER_H;
            int tabs = jv ? 4 : 3;
            int tw = (CELL_W * 2 + COL_GAP - 4) / tabs;
            drawTab(ctx, tr, "Модули", panelX + PAD, tabY, tw, menuTab == 0);
            drawTab(ctx, tr, "Вид", panelX + PAD + tw + 2, tabY, tw, menuTab == 1);
            drawTab(ctx, tr, "Перемещ.", panelX + PAD + (tw + 2) * 2, tabY, tw, menuTab == 2);
            if (jv) drawTab(ctx, tr, "Джарвис", panelX + PAD + (tw + 2) * 3, tabY, tw, menuTab == 3);

            int gridTop = tabY + TAB_H;

            if (edit) {
                // панели ПОВЕРХ меню — видны целиком, их можно таскать мышкой (как в CM)
                HudRenderer.renderGameplay(ctx, mc);
                HudRenderer.textC(ctx, tr, "ТАЩИ ПАНЕЛИ МЫШКОЙ ПО ЭКРАНУ · Esc — готово",
                        panelX + panelW / 2, panelY + panelH - 10, HudRenderer.C_DIM);
            } else if (jvTab) {
                // 1.0.8: настройки VertexJarvis (файл vertex-jarvis.json, мод сам подхватит)
                drawJarvis(ctx, tr, gridTop, rows, mouseX, mouseY, acc);
                HudRenderer.textC(ctx, tr, "ЛКМ/Enter — переключить · −/+ — меньше/больше · город — ЛКМ = поиск · Esc — закрыть",
                        panelX + panelW / 2, panelY + panelH - 10, HudRenderer.C_DIM);
            } else if (!view) {
                drawModules(ctx, tr, mc, gridTop, rows, mouseX, mouseY);
                HudRenderer.textC(ctx, tr, "ЛКМ — вкл/выкл · Размер/цвет — «Вид» · Перетащить — «Перемещ.» · Esc — закрыть",
                        panelX + panelW / 2, panelY + panelH - 10, HudRenderer.C_DIM);
            } else {
                drawView(ctx, tr, mc, gridTop, rows, mouseX, mouseY, acc);
                HudRenderer.textC(ctx, tr, "−/+ размер · сброс поз. · цвет · Перетащить — «Перемещ.» · Esc — закрыть",
                        panelX + panelW / 2, panelY + panelH - 10, HudRenderer.C_DIM);
            }

            pollInput(mc);
        } catch (Throwable t) {
            HudRenderer.logErr(t);
        }
    }

    /** 1.0.8: сетка настроек VertexJarvis — как «Модули», но справа значение. */
    private void drawJarvis(DrawContext ctx, TextRenderer tr,
                            int top, int rows, double mouseX, double mouseY, int acc) {
        for (int i = 0; i < JarvisSettings.ROWS; i++) {
            int col = i / rows, row = i % rows;
            int cx = panelX + PAD + col * (CELL_W + COL_GAP);
            int cy = top + row * ROW_H;
            boolean sel = i == jvSel;
            boolean hovered = mouseY >= cy && mouseY < cy + ROW_H - 1
                    && mouseX >= cx && mouseX < cx + CELL_W;
            if (sel) {
                ctx.fill(cx, cy, cx + CELL_W, cy + ROW_H - 1, HudRenderer.C_HOVER);
                ctx.fill(cx, cy, cx + 1, cy + ROW_H - 1, acc);
            } else if (hovered) {
                ctx.fill(cx, cy, cx + CELL_W, cy + ROW_H - 1, HudRenderer.C_HOVER);
            }
            HudRenderer.textL(ctx, tr, JarvisSettings.label(i), cx + 5, cy + 3,
                    (sel || hovered) ? HudRenderer.C_TEXT : HudRenderer.C_DIM);
            HudRenderer.textR(ctx, tr, JarvisSettings.valueText(i), cx + CELL_W - 5, cy + 3,
                    sel ? acc : HudRenderer.C_TEXT);
        }
    }

    private void drawTab(DrawContext ctx, TextRenderer tr, String label, int x, int y, int w, boolean active) {
        ctx.fill(x, y, x + w, y + TAB_H - 1, active ? HudRenderer.C_HOVER : HudRenderer.C_KEY_OFF);
        if (active) ctx.fill(x, y + TAB_H - 2, x + w, y + TAB_H - 1, HudRenderer.accent());
        HudRenderer.textC(ctx, tr, label, x + w / 2, y + 3, active ? HudRenderer.C_TEXT : HudRenderer.C_DIM);
    }

    private void drawModules(DrawContext ctx, TextRenderer tr, MinecraftClient mc,
                             int top, int rows, double mouseX, double mouseY) {
        int n = Config.IDS.length;
        for (int i = 0; i < n; i++) {
            int col = i / rows, row = i % rows;
            int cx = panelX + PAD + col * (CELL_W + COL_GAP);
            int cy = top + row * ROW_H;
            boolean sel = i == menuSel;
            boolean hovered = mouseY >= cy && mouseY < cy + ROW_H - 1
                    && mouseX >= cx && mouseX < cx + CELL_W;
            if (sel || hovered) ctx.fill(cx, cy, cx + CELL_W, cy + ROW_H - 1, HudRenderer.C_HOVER);
            boolean v = VertexCore.CONFIG.get(Config.IDS[i]);
            HudRenderer.textL(ctx, tr, HudRenderer.menuLabel(i), cx + 5, cy + 3,
                    (sel || hovered) ? HudRenderer.C_TEXT : HudRenderer.C_DIM);
            String st = v ? "ВКЛ" : "ВЫКЛ";
            HudRenderer.textR(ctx, tr, st, cx + CELL_W - 5, cy + 3, v ? HudRenderer.accent() : 0xFF5A6472);
        }
    }

    private void drawView(DrawContext ctx, TextRenderer tr, MinecraftClient mc,
                          int top, int rows, double mouseX, double mouseY, int acc) {
        // 1) сетка панелей с текущим масштабом
        int n = Config.VIEW_IDS.length;
        int selBottom = top + rows * ROW_H;
        for (int i = 0; i < n; i++) {
            int col = i / rows, row = i % rows;
            int cx = panelX + PAD + col * (CELL_W + COL_GAP);
            int cy = top + row * ROW_H;
            boolean sel = i == viewSel;
            boolean hovered = mouseY >= cy && mouseY < cy + ROW_H - 1
                    && mouseX >= cx && mouseX < cx + CELL_W;
            if (sel) {
                ctx.fill(cx, cy, cx + CELL_W, cy + ROW_H - 1, HudRenderer.C_HOVER);
                ctx.fill(cx, cy, cx + 1, cy + ROW_H - 1, acc);
            } else if (hovered) {
                ctx.fill(cx, cy, cx + CELL_W, cy + ROW_H - 1, HudRenderer.C_HOVER);
            }
            HudRenderer.textL(ctx, tr, HudRenderer.widgetLabel(Config.VIEW_IDS[i]), cx + 5, cy + 3,
                    sel ? HudRenderer.C_TEXT : HudRenderer.C_DIM);
            double s = VertexCore.CONFIG.scale(Config.VIEW_IDS[i]);
            HudRenderer.textR(ctx, tr, String.format("×%.1f", s), cx + CELL_W - 5, cy + 3,
                    Math.abs(s - 1.0) > 0.001 ? acc : 0xFF5A6472);
        }

        // 2) строка управления выбранным виджетом: [−] ×1.0 [+] [Сброс поз]
        String id = Config.VIEW_IDS[viewSel];
        int cy = selBottom + 2;
        int bw = 20;
        int x0 = panelX + PAD;
        ctrlMinus = new int[]{x0, cy, bw, CTRL_H - 1};
        button(ctx, tr, "−", x0, cy, bw, CTRL_H - 1, inBox(mouseX, mouseY, ctrlMinus));
        ctrlScale = new int[]{x0 + bw + 2, cy, 44, CTRL_H - 1};
        ctx.fill(x0 + bw + 2, cy, x0 + bw + 2 + 44, cy + CTRL_H - 1, HudRenderer.C_KEY_OFF);
        HudRenderer.textC(ctx, tr, String.format("×%.1f", VertexCore.CONFIG.scale(id)),
                x0 + bw + 2 + 22, cy + 3, HudRenderer.C_TEXT);
        ctrlPlus = new int[]{x0 + bw + 48, cy, bw, CTRL_H - 1};
        button(ctx, tr, "+", x0 + bw + 48, cy, bw, CTRL_H - 1, inBox(mouseX, mouseY, ctrlPlus));
        ctrlReset = new int[]{x0 + bw * 2 + 52, cy, CELL_W + COL_GAP - (bw * 2 + 52) - 2, CTRL_H - 1};
        int rw = ctrlReset[2];
        button(ctx, tr, "Сброс поз.", x0 + bw * 2 + 52, cy, rw, CTRL_H - 1, inBox(mouseX, mouseY, ctrlReset));

        // 3) цвет акцента — пресеты
        int cy2 = cy + CTRL_H + 2;
        swatchN = Config.ACCENT_NAMES.length;
        swatchW = 18;
        swatchH = CTRL_H - 2;
        swatches = new int[]{x0, cy2, swatchN * (swatchW + 2) - 2, swatchH};
        for (int i = 0; i < swatchN; i++) {
            int sx = x0 + i * (swatchW + 2);
            boolean cur = Config.ACCENT_NAMES[i].equals(VertexCore.CONFIG.accent);
            ctx.fill(sx, cy2, sx + swatchW, cy2 + swatchH, Config.ACCENT_COLORS[i]);
            if (cur) {
                ctx.fill(sx - 1, cy2 - 1, sx + swatchW + 1, cy2 + swatchH + 1, HudRenderer.C_TEXT);
            } else if (mouseX >= sx && mouseX < sx + swatchW && mouseY >= cy2 && mouseY < cy2 + swatchH) {
                ctx.fill(sx, cy2, sx + swatchW, cy2 + 1, HudRenderer.C_TEXT);
            }
        }
        HudRenderer.textR(ctx, tr, "цвет панелей", panelX + panelW - PAD, cy2 + 3, HudRenderer.C_DIM);
    }

    private void button(DrawContext ctx, TextRenderer tr, String label, int x, int y, int w, int h, boolean hovered) {
        ctx.fill(x, y, x + w, y + h, hovered ? HudRenderer.C_HOVER : HudRenderer.C_KEY_OFF);
        ctx.fill(x, y + h - 1, x + w, y + h, HudRenderer.C_BORDER);
        HudRenderer.textC(ctx, tr, label, x + w / 2, y + 3, hovered ? HudRenderer.C_TEXT : HudRenderer.C_DIM);
    }

    private static boolean inBox(double mx, double my, int[] b) {
        return b != null && mx >= b[0] && mx < b[0] + b[2] && my >= b[1] && my < b[1] + b[3];
    }

    private void pollInput(MinecraftClient mc) {
        long win = mc.getWindow().getHandle();
        boolean view = menuTab == 1;
        boolean edit = menuTab == 2;
        boolean jv = JarvisSettings.available();
        boolean jvTab = jv && menuTab == 3;
        int n = view ? Config.VIEW_IDS.length : (edit ? 0 : (jvTab ? JarvisSettings.ROWS : Config.IDS.length));
        int rows = (n + COLS - 1) / COLS;

        boolean up = GLFW.glfwGetKey(win, GLFW.GLFW_KEY_UP) == GLFW.GLFW_PRESS;
        boolean down = GLFW.glfwGetKey(win, GLFW.GLFW_KEY_DOWN) == GLFW.GLFW_PRESS;
        boolean left = GLFW.glfwGetKey(win, GLFW.GLFW_KEY_LEFT) == GLFW.GLFW_PRESS;
        boolean right = GLFW.glfwGetKey(win, GLFW.GLFW_KEY_RIGHT) == GLFW.GLFW_PRESS;
        boolean enter = GLFW.glfwGetKey(win, GLFW.GLFW_KEY_ENTER) == GLFW.GLFW_PRESS
                || GLFW.glfwGetKey(win, GLFW.GLFW_KEY_KP_ENTER) == GLFW.GLFW_PRESS;
        boolean tab = GLFW.glfwGetKey(win, GLFW.GLFW_KEY_TAB) == GLFW.GLFW_PRESS;
        boolean minus = GLFW.glfwGetKey(win, GLFW.GLFW_KEY_MINUS) == GLFW.GLFW_PRESS
                || GLFW.glfwGetKey(win, GLFW.GLFW_KEY_KP_SUBTRACT) == GLFW.GLFW_PRESS;
        boolean plus = GLFW.glfwGetKey(win, GLFW.GLFW_KEY_EQUAL) == GLFW.GLFW_PRESS
                || GLFW.glfwGetKey(win, GLFW.GLFW_KEY_KP_ADD) == GLFW.GLFW_PRESS;

        if (tab && !prevTab) menuTab = (menuTab + 1) % (jv ? 4 : 3);
        if (!edit) {
            if (up && !prevUp) moveSel(n, -1);
            if (down && !prevDown) moveSel(n, 1);
            if (left && !prevLeft) moveSel(n, -rows);
            if (right && !prevRight) moveSel(n, rows);
            if (enter && !prevEnter) {
                if (view) cycleScale(1);
                else if (jvTab) JarvisSettings.adjust(jvSel, 1);
                else HudRenderer.toggle(menuSel);
            }
        }
        if (view) {
            if (minus && !prevMinus) cycleScale(-1);
            if (plus && !prevPlus) cycleScale(1);
        } else if (jvTab) {
            // 1.0.8: числовые строки — меньше/больше, остальные — тоже переключение
            if (minus && !prevMinus) JarvisSettings.adjust(jvSel, -1);
            if (plus && !prevPlus) JarvisSettings.adjust(jvSel, 1);
        }
        prevUp = up; prevDown = down; prevLeft = left; prevRight = right; prevEnter = enter;
        prevTab = tab; prevMinus = minus; prevPlus = plus;

        boolean l = GLFW.glfwGetMouseButton(win, GLFW.GLFW_MOUSE_BUTTON_LEFT) == GLFW.GLFW_PRESS;
        if (l && !prevLMB) {
            double mx2 = HudRenderer.mouseX, my2 = HudRenderer.mouseY;
            // вкладки
            int tabY = panelY + HEADER_H;
            int tw = (CELL_W * 2 + COL_GAP - 4) / (jv ? 4 : 3);
            if (my2 >= tabY && my2 < tabY + TAB_H) {
                if (mx2 >= panelX + PAD && mx2 < panelX + PAD + tw) menuTab = 0;
                else if (mx2 >= panelX + PAD + tw + 2 && mx2 < panelX + PAD + tw * 2 + 2) menuTab = 1;
                else if (mx2 >= panelX + PAD + (tw + 2) * 2 && mx2 < panelX + PAD + (tw + 2) * 2 + tw) menuTab = 2;
                else if (jv && mx2 >= panelX + PAD + (tw + 2) * 3 && mx2 < panelX + PAD + (tw + 2) * 3 + tw) menuTab = 3;
            }
            if (edit) {
                // на вкладке «Перемещ.» клики по панели меню ничего не делают:
                // перетаскивание панелей обрабатывает HudRenderer.handleDrag (вне панели меню)
            } else if (view) {
                if (inBox(mx2, my2, ctrlMinus)) cycleScale(-1);
                else if (inBox(mx2, my2, ctrlPlus)) cycleScale(1);
                else if (inBox(mx2, my2, ctrlReset)) resetCurrent();
                else if (swatches != null && mx2 >= swatches[0] && mx2 < swatches[0] + swatches[2]
                        && my2 >= swatches[1] && my2 < swatches[1] + swatches[3]) {
                    int idx = (int) ((mx2 - swatches[0]) / (swatchW + 2));
                    if (idx >= 0 && idx < swatchN) {
                        VertexCore.CONFIG.accent = Config.ACCENT_NAMES[idx];
                        VertexCore.CONFIG.save();
                    }
                } else {
                    pickViewCell(mx2, my2, rows);
                }
            } else if (jvTab) {
                pickJarvisCell(mx2, my2, rows);
            } else {
                pickModuleCell(mx2, my2, rows);
            }
        }
        prevLMB = l;

        boolean rs = GLFW.glfwGetKey(win, GLFW.GLFW_KEY_RIGHT_SHIFT) == GLFW.GLFW_PRESS;
        if (rs && !prevRShift) mc.setScreen(null);
        prevRShift = rs;
    }

    private void moveSel(int n, int d) {
        if (menuTab == 2) return; // на вкладке «Перемещ.» списка нет
        if (menuTab == 1) viewSel = (viewSel + n + d) % n;
        else if (menuTab == 3) jvSel = (jvSel + n + d) % n;
        else menuSel = (menuSel + n + d) % n;
    }

    private void cycleScale(int dir) {
        String id = Config.VIEW_IDS[viewSel];
        double s = VertexCore.CONFIG.scale(id) + dir * 0.1;
        VertexCore.CONFIG.setScale(id, s);
        VertexCore.CONFIG.save();
    }

    private void resetCurrent() {
        String id = Config.VIEW_IDS[viewSel];
        VertexCore.CONFIG.resetWidget(id);
        VertexCore.CONFIG.save();
    }

    private void pickViewCell(double mx2, double my2, int rows) {
        int n = Config.VIEW_IDS.length;
        int top = panelY + HEADER_H + TAB_H;
        for (int i = 0; i < n; i++) {
            int cx = panelX + PAD + (i / rows) * (CELL_W + COL_GAP);
            int cy = top + (i % rows) * ROW_H;
            if (mx2 >= cx && mx2 < cx + CELL_W && my2 >= cy && my2 < cy + ROW_H) {
                viewSel = i;
                return;
            }
        }
    }

    /** 1.0.8: клик по строке настроек Джарвиса — выбрать и переключить. 1.0.10: «Погода (город)» — окно поиска. */
    private void pickJarvisCell(double mx2, double my2, int rows) {
        int top = panelY + HEADER_H + TAB_H;
        for (int i = 0; i < JarvisSettings.ROWS; i++) {
            int cx = panelX + PAD + (i / rows) * (CELL_W + COL_GAP);
            int cy = top + (i % rows) * ROW_H;
            if (mx2 >= cx && mx2 < cx + CELL_W && my2 >= cy && my2 < cy + ROW_H) {
                jvSel = i;
                if (i == JarvisSettings.R_CITY) {
                    // 1.0.10: город — через окно поиска по базе городов
                    MinecraftClient.getInstance().setScreen(new CitySearchScreen());
                    return;
                }
                JarvisSettings.adjust(i, 1);
                return;
            }
        }
    }

    private void pickModuleCell(double mx2, double my2, int rows) {
        int n = Config.IDS.length;
        int top = panelY + HEADER_H + TAB_H;
        for (int i = 0; i < n; i++) {
            int cx = panelX + PAD + (i / rows) * (CELL_W + COL_GAP);
            int cy = top + (i % rows) * ROW_H;
            if (mx2 >= cx && mx2 < cx + CELL_W && my2 >= cy && my2 < cy + ROW_H) {
                menuSel = i;
                HudRenderer.toggle(i);
                return;
            }
        }
    }
}
