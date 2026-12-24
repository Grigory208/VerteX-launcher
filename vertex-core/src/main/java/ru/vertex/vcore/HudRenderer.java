package ru.vertex.vcore;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.network.PlayerListEntry;
import net.minecraft.client.resource.language.I18n;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.effect.StatusEffect;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.player.HungerManager;
import net.minecraft.item.ItemStack;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.entity.TntEntity;
import net.minecraft.text.Text;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import org.lwjgl.glfw.GLFW;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * VerteX HUD: 15 модулей в стиле лаунчера + меню-оверлей.
 * Живёт на хвосте InGameHud.render.
 *
 * Правила версионной устойчивости (проверено побайтово: client-1.21.1.jar vs
 * client-1.21.11.jar, дескрипторы сведены в intermediary-неймспейс):
 *  - ввод ТОЛЬКО через LWJGL GLFW (glfwGetKey / glfwGetMouseButton / glfwGetCursorPos);
 *  - текст ТОЛЬКО drawCenteredTextWithShadow(TR, Text, int, int, int) — совпадает в обеих версиях;
 *  - иконки предметов ТОЛЬКО drawItem(ItemStack, int, int, int) = method_55231 (Lclass_1799;III)V;
 *  - меню — НЕ Screen (Screen.render сломан между версиями), а оверлей прямо в HUD;
 *  - масштаб мыши = framebufferWidth / scaledWidth (оба ()I);
 *  - каждый модуль в своём try/catch с throttle ошибок — падение одного не роняет HUD;
 *  - скорость по дельтам координат (getVelocity сломан в 1.21.11),
 *    броня через getEquippedStack (getArmorStack/getStack отсутствуют в 1.21.11),
 *    насыщение через getHungerManager().getSaturationLevel(),
 *    пинг через getGameProfile().id() + getPlayerListEntry (getUuid не совпадает между версиями).
 *
 * Панели: у каждой id, целевая позиция (из конфига либо авто) и текущая
 * анимированная позиция (lerp). При открытом меню (правый Shift) любую панель
 * можно перетащить ЛКМ — позиция сохраняется в конфиг.
 */
public final class HudRenderer {
    // ===== панель-виджет =====
    private static final class Widget {
        final String id;
        int tx, ty;        // целевая позиция
        float cx, cy;      // анимированная текущая позиция
        int w, h;          // размер последнего кадра
        Widget(String id) { this.id = id; }
    }

    private static final Map<String, Widget> widgets = new LinkedHashMap<>();

    private static long window = 0;
    private static boolean prevRShift = false;
    private static boolean prevLMB = false;
    private static boolean prevRMB = false;
    private static boolean prevDragLMB = false;

    // меню — настоящий Screen (VcMenuScreen); тут только флаг «открыто» для drag/hover
    /** true только в режиме редактирования (вкладка «Перемещ.»); меняет VcMenuScreen. */
    static boolean menuOpen = false;

    // drag
    private static String dragId = null;
    private static int dragDX, dragDY;

    // мышь (GUI-координаты)
    static double mouseX = -1, mouseY = -1, mouseScale = 1;
    private static long lastErrLog = 0;

    // CPS
    private static final ArrayDeque<Long> leftClicks = new ArrayDeque<>();
    private static final ArrayDeque<Long> rightClicks = new ArrayDeque<>();

    // скорость (дельты координат)
    private static double prevX, prevZ;
    private static long prevSpeedT = 0;
    private static double speedEMA = -1;

    // комбо-счётчик
    private static int combo = 0;
    private static long lastComboHit = 0;
    private static boolean wasHurt = false;

    // часы
    private static final SimpleDateFormat TIME_FMT = new SimpleDateFormat("HH:mm:ss");

    // ===== палитра лаунчера VerteX (src/index.css) =====
    static final int C_BG      = 0x8C0A0E16; // #0A0E16 фон, полупрозрачный (45%) — виджеты просвечивают
    static final int C_BORDER  = 0xB4243044; // #243044 рамки, полупрозрачные
    static final int C_HOVER   = 0x8C1A2433; // подсветка, полупрозрачная
    static final int C_TEXT    = 0xFFE2E8F0; // #E2E8F0 основной текст
    static final int C_DIM     = 0xFF8A94A6; // приглушённый
    static final int C_ACCENT  = 0xFF00E676; // акцент по умолчанию (#00E676)

    /** текущий акцентный цвет (настраивается во вкладке «Вид»). */
    static int accent() {
        try {
            return Config.accentColor(VertexCore.CONFIG.accent);
        } catch (Throwable t) {
            return C_ACCENT;
        }
    }

    /** масштаб панели в целых пикселях. */
    static int sc(String id, int v) {
        return (int) Math.round(v * VertexCore.CONFIG.scale(id));
    }
    static final int C_KEY_ON  = 0x99111827; // активная клавиша, полупрозрачная
    static final int C_KEY_OFF = 0x600A0E16; // стеклянный тёмный
    static final int C_FILL    = 0x2E0A0E16; // 1.0.14: прозрачная заливка панелей (видно мир)
    static final int C_BAD     = 0xFFFF5470; // тревожный (пинг/прочность)

    private HudRenderer() {}

    // ================= главный вход =================
    public static void onHud(DrawContext ctx, MinecraftClient mc) {
        try {
            window = mc.getWindow().getHandle();
            // меню теперь настоящий Screen (как в CM): курсор свободен, игра не получает клики
            // drag/обводка только в режиме редактирования — вкладка «Перемещ.» меню
            menuOpen = mc.currentScreen instanceof VcMenuScreen && VcMenuScreen.isEditTab();
            CitySearchScreen.ensureRestored(mc); // 1.0.10: вернуть родной char-callback, если поиск закрыли Esc
            handleMenuKey(mc);
            updateCombo(mc);
            trackClicks();
            handleToggleSprint(mc);
            handleToggleSneak(mc);
            handleFullbright(mc);
            // 1.0.11: подсветка кровати (Бедварс) — под панелями HUD
            BedTutor.render(ctx, mc);
            renderGameplay(ctx, mc);
            // скан мира — раз в 15 кадров, после рендера (даже при открытом меню)
            BedTutor.update(mc);
        } catch (Throwable t) {
            logErr(t);
        }
    }

    /** Игровой слой: drag + виджеты. Общий для onHud и VcMenuScreen (вкладка «Перемещ.»). */
    public static void renderGameplay(DrawContext ctx, MinecraftClient mc) {
        if (mc.player == null) return;
        try {
            if (VertexCore.CONFIG.pet) drawPet(ctx, mc);
            if (menuOpen) handleDrag(); // перетаскивание панелей при открытом меню
            drawWidgets(ctx, mc);
        } catch (Throwable t) {
            logErr(t);
        }
    }

    static void logErr(Throwable t) {
        long now = System.currentTimeMillis();
        if (now - lastErrLog > 10_000) {
            lastErrLog = now;
            VertexCore.LOGGER.warn("[vcore] HUD пропущен: {}", t.toString());
        }
    }

    // ================= компоновка и отрисовка панелей =================
    private static void drawWidgets(DrawContext ctx, MinecraftClient mc) {
        final int sw = mc.getWindow().getScaledWidth();
        final int sh = mc.getWindow().getScaledHeight();
        final TextRenderer tr = mc.textRenderer;

        // правый верхний угол — стек текстовых панелей; контент собирается раз в кадр,
        // панели с пустым значением (нет TNT рядом и т.п.) не занимают место
        String[] stackIds = {"fps", "ping", "server", "memory", "clock",
                "direction", "speed", "reach", "combo", "tnt", "saturation", "coords"};
        int stackY = 4;
        for (String id : stackIds) {
            if (!VertexCore.CONFIG.get(id)) continue;
            try {
                String[] lv = content(id, mc);
                if (lv == null) continue;
                int w = sc(id, tr.getWidth(lv[0] + " ") + tr.getWidth(lv[1]) + 10);
                int used = drawTextWidget(id, ctx, tr, lv, w, sw - 6 - w, stackY);
                stackY += used + 3; // компактный шаг, как в CM: панель 13 + зазор 3
            } catch (Throwable t) {
                logErr(t);
            }
        }
        if (VertexCore.CONFIG.effects) {
            try {
                drawEffects(ctx, mc, sw - 8, stackY);
            } catch (Throwable t) {
                logErr(t);
            }
        }
        if (VertexCore.CONFIG.waila) {
            try { drawWaila(ctx, mc, sw); } catch (Throwable t) { logErr(t); }
        }
        if (VertexCore.CONFIG.keystrokes) {
            try { drawKeystrokes(ctx, mc, sw, sh); } catch (Throwable t) { logErr(t); }
        }
        if (VertexCore.CONFIG.armor) {
            try { drawArmor(ctx, mc, sw, sh); } catch (Throwable t) { logErr(t); }
        }
    }

    /** [label, value] для текстовых панелей; null — панель скрыть. */
    private static String[] content(String id, MinecraftClient mc) {
        switch (id) {
            case "fps": return new String[]{"FPS", String.valueOf(mc.getCurrentFps())};
            case "ping": {
                try {
                    var nh = mc.getNetworkHandler();
                    if (nh == null) return new String[]{"Пинг", "—"};
                    PlayerListEntry e = nh.getPlayerListEntry(mc.player.getGameProfile().id()); // authlib 6+: getId → id
                    int p = e == null ? -1 : e.getLatency();
                    String v = p < 0 ? "—" : p + " мс";
                    return new String[]{"Пинг", v};
                } catch (Throwable t) { return new String[]{"Пинг", "—"}; }
            }
            case "server": {
                try {
                    var entry = mc.getCurrentServerEntry();
                    return new String[]{"Сервер", entry != null && entry.address != null ? entry.address : "локальный мир"};
                } catch (Throwable t) { return new String[]{"Сервер", "—"}; }
            }
            case "memory": {
                Runtime rt = Runtime.getRuntime();
                long used = (rt.totalMemory() - rt.freeMemory()) >> 20;
                long max = rt.maxMemory() >> 20;
                return new String[]{"ОЗУ", used + "/" + max + " МБ"};
            }
            case "clock": {
                return new String[]{"Время", TIME_FMT.format(new Date())};
            }
            case "direction": {
                float yaw = mc.player.getYaw();
                String[] names = {"Юг", "Юго-Запад", "Запад", "Северо-Запад",
                        "Север", "Северо-Восток", "Восток", "Юго-Восток"};
                int idx = (int) Math.floor((MathHelper.wrapDegrees(yaw) + 360 + 22.5) / 45.0) % 8;
                return new String[]{"Компас", names[idx]};
            }
            case "speed": {
                return new String[]{"Скорость", String.format("%.1f м/с", currentSpeed(mc))};
            }
            case "reach": {
                try {
                    if (mc.crosshairTarget instanceof EntityHitResult ehr) {
                        Entity en = ehr.getEntity();
                        return new String[]{"Дистанция", String.format("%.1f бл", mc.player.distanceTo(en))};
                    }
                } catch (Throwable ignored) {
                }
                return new String[]{"Дистанция", "—"};
            }
            case "combo": {
                return new String[]{"Комбо", String.valueOf(combo)};
            }
            case "tnt": {
                try {
                    if (mc.world != null) {
                        double px = mc.player.getX(), py = mc.player.getY(), pz = mc.player.getZ();
                        Box box = new Box(px - 64, py - 64, pz - 64, px + 64, py + 64, pz + 64);
                        List<TntEntity> tnts = mc.world.getEntitiesByClass(TntEntity.class, box, t -> true);
                        if (tnts != null && !tnts.isEmpty()) {
                            TntEntity closest = null;
                            double best = Double.MAX_VALUE;
                            for (TntEntity t : tnts) {
                                double dd = mc.player.distanceTo(t);
                                if (dd < best) { best = dd; closest = t; }
                            }
                            if (closest != null) {
                                float sec = Math.max(0, closest.getFuse()) / 20f;
                                return new String[]{"TNT", String.format("%.1f с", sec)};
                            }
                        }
                    }
                } catch (Throwable ignored) {
                }
                return null; // рядом нет TNT — панель не рисуем
            }
            case "saturation": {
                try {
                    HungerManager hm = mc.player.getHungerManager();
                    return new String[]{"Насыщение", String.format("%.1f", hm.getSaturationLevel())};
                } catch (Throwable t) { return new String[]{"Насыщение", "—"}; }
            }
            case "coords": {
                return new String[]{"XYZ", String.format("%.0f, %.0f, %.0f",
                        mc.player.getX(), mc.player.getY(), mc.player.getZ())};
            }
        }
        return new String[]{"?", "—"};
    }

    private static double currentSpeed(MinecraftClient mc) {
        long now = System.currentTimeMillis();
        double x = mc.player.getX(), z = mc.player.getZ();
        if (prevSpeedT == 0) {
            prevX = x; prevZ = z; prevSpeedT = now;
            speedEMA = 0;
        } else if (now - prevSpeedT >= 200) {
            double dt = (now - prevSpeedT) / 1000.0;
            double dx = x - prevX, dz = z - prevZ;
            double sp = Math.sqrt(dx * dx + dz * dz) / Math.max(dt, 0.001);
            speedEMA = speedEMA < 0 ? sp : speedEMA * 0.7 + sp * 0.3;
            prevX = x; prevZ = z; prevSpeedT = now;
        }
        return Math.max(speedEMA, 0);
    }

    /** Текстовая панель «метка значение». autoX/autoY — авто-позиция, если в конфиге нет сохранённой.
     *  Возвращает высоту панели (для шага стека). Масштаб — геометрией (рамки/отступы), шрифт 8px, как в CM. */
    private static int drawTextWidget(String id, DrawContext ctx, TextRenderer tr,
                                      String[] lv, int w, int autoX, int autoY) {
        int lw = tr.getWidth(lv[0] + " ");
        int pad = sc(id, 5), h = sc(id, 13); // компакт: текст 8px + отступы

        Widget wd = place(id, w, h, autoX, autoY);
        int x = (int) wd.cx, y = (int) wd.cy;
        panel(ctx, x, y, w, h, hover(wd));
        int ty = y + (h - 8) / 2;
        textL(ctx, tr, lv[0] + " ", x + pad, ty, accent()); // 1.0.14: подпись в цвете темы
        textL(ctx, tr, lv[1], x + pad + lw, ty, C_TEXT);
        return h;
    }

    /** Назначает виджету целевую позицию (конфиг или авто) и продвигает анимацию. */
    private static Widget place(String id, int w, int h, int autoX, int autoY) {
        MinecraftClient mc = MinecraftClient.getInstance();
        int sw = mc.getWindow().getScaledWidth();
        int sh = mc.getWindow().getScaledHeight();

        Widget wd = widgets.computeIfAbsent(id, Widget::new);
        wd.w = w; wd.h = h;
        if (!id.equals(dragId)) {
            // во время drag цель уже ведёт мышка — НЕ перетирать из конфига/авто,
            // иначе панель «прыгает» назад на место каждый кадр и drag не работает
            int[] saved = VertexCore.CONFIG.positions.get(id);
            if (saved != null && saved.length >= 2) {
                wd.tx = Math.max(0, Math.min(saved[0], sw - w));
                wd.ty = Math.max(0, Math.min(saved[1], sh - h));
            } else {
                wd.tx = autoX;
                wd.ty = autoY;
            }
        }
        animate(wd);
        return wd;
    }

    /** Плавное движение к целевой позиции. */
    private static void animate(Widget wd) {
        if (wd.cx == 0 && wd.cy == 0) { wd.cx = wd.tx; wd.cy = wd.ty; }
        wd.cx += (wd.tx - wd.cx) * 0.35f;
        wd.cy += (wd.ty - wd.cy) * 0.35f;
    }

    private static boolean hover(Widget wd) {
        return menuOpen && mouseX >= wd.cx && mouseX < wd.cx + wd.w && mouseY >= wd.cy && mouseY < wd.cy + wd.h;
    }

    private static void panel(DrawContext ctx, int x, int y, int w, int h, boolean hovered) {
        // 1.0.14: панели прозрачные, контур и подписи — в цвете темы (акцент VertexCore, вкладка «Вид»);
        // при открытом меню все панели в «режиме редактирования»: обводка акцентом (как в CM),
        // подсказывая, что их можно тащить мышкой
        int border = (accent() & 0x00FFFFFF)
                | (hovered ? 0xE8000000 : (menuOpen ? 0x50000000 : 0x88000000));
        ctx.fill(x - 1, y - 1, x + w + 1, y + h + 1, border);
        ctx.fill(x, y, x + w, y + h, C_FILL);
    }

    // ================= Питомец (летающий предмет за курсором) =================
    private static float petX = -1, petY = -1;

    private static void drawPet(DrawContext ctx, MinecraftClient mc) {
        try {
            ItemStack st = mc.player.getMainHandStack();
            if (st == null || st.isEmpty()) return;
            updateMouse(); // курсор нужен даже с закрытым меню
            if (petX < 0) { petX = (float) mouseX - 8; petY = (float) mouseY - 14; }
            // хвост: предмет плавно догоняет курсор с инерцией
            petX += ((float) mouseX - 8 - petX) * 0.12f;
            petY += ((float) mouseY - 14 - petY) * 0.12f;
            float bob = (float) Math.sin(System.currentTimeMillis() / 300.0) * 2.0f;
            ctx.drawItem(st, (int) petX, (int) (petY + bob), 0);
        } catch (Throwable t) {
            logErr(t);
        }
    }

    // ================= комбо-счётчик =================
    private static void updateCombo(MinecraftClient mc) {
        if (mc.player == null) { combo = 0; wasHurt = false; return; }
        try {
            long now = System.currentTimeMillis();
            // сброс при получении урона (hurtTime: field_6235, стабилен в обеих версиях)
            boolean hurt = mc.player.hurtTime > 0;
            if (hurt && !wasHurt) combo = 0;
            wasHurt = hurt;
            // сброс по таймауту 6с без ударов
            if (combo > 0 && now - lastComboHit > 6000) combo = 0;
            // удар по сущности в прицеле рядом с нами
            boolean l = GLFW.glfwGetMouseButton(window, GLFW.GLFW_MOUSE_BUTTON_LEFT) == GLFW.GLFW_PRESS;
            if (l && !prevLMB) {
                try {
                    if (mc.crosshairTarget instanceof EntityHitResult ehr
                            && mc.player.distanceTo(ehr.getEntity()) <= 4.5f) {
                        combo++;
                        lastComboHit = now;
                        critBurst(mc, ehr.getEntity()); // кастомные частицы после крита
                    }
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable t) {
            logErr(t);
        }
    }

    /** Кастомный всплеск частиц вокруг цели удара (клиентский визуал, как в Lunar). */
    private static void critBurst(MinecraftClient mc, Entity target) {
        if (!VertexCore.CONFIG.critParticles || mc.world == null) return;
        try {
            double x = target.getX(), y = target.getY() + target.getHeight() * 0.6, z = target.getZ();
            for (int i = 0; i < 10; i++) {
                double a = (Math.PI * 2 * i) / 10.0;
                mc.world.addParticleClient(ParticleTypes.CRIT,
                        x + Math.cos(a) * 0.4, y, z + Math.sin(a) * 0.4,
                        Math.cos(a) * 0.15, 0.15, Math.sin(a) * 0.15);
            }
            mc.world.addParticleClient(ParticleTypes.ENCHANTED_HIT, x, y + 0.4, z, 0, 0.1, 0);
        } catch (Throwable t) {
            logErr(t);
        }
    }

    // ================= WAILA =================
    private static void drawWaila(DrawContext ctx, MinecraftClient mc, int sw) {
        Text text = null;
        try {
            if (mc.crosshairTarget instanceof EntityHitResult ehr) {
                text = ehr.getEntity().getType().getName();
            } else if (mc.crosshairTarget instanceof BlockHitResult bhr && mc.world != null) {
                text = mc.world.getBlockState(bhr.getBlockPos()).getBlock().getName();
            }
        } catch (Throwable t) {
            text = null;
        }
        if (text == null) return;

        TextRenderer tr = mc.textRenderer;
        int w = sc("waila", tr.getWidth(text) + 10), h = sc("waila", 13);
        Widget wd = place("waila", w, h, (sw - w) / 2, 3);
        int x = (int) wd.cx, y = (int) wd.cy;
        panel(ctx, x, y, w, h, hover(wd));
        ctx.drawCenteredTextWithShadow(tr, text, x + w / 2, y + (h - 8) / 2, C_TEXT);
    }

    // ================= Keystrokes + CPS =================
    private static void drawKeystrokes(DrawContext ctx, MinecraftClient mc, int sw, int sh) {
        boolean w = GLFW.glfwGetKey(window, GLFW.GLFW_KEY_W) == GLFW.GLFW_PRESS;
        boolean a = GLFW.glfwGetKey(window, GLFW.GLFW_KEY_A) == GLFW.GLFW_PRESS;
        boolean s = GLFW.glfwGetKey(window, GLFW.GLFW_KEY_S) == GLFW.GLFW_PRESS;
        boolean d = GLFW.glfwGetKey(window, GLFW.GLFW_KEY_D) == GLFW.GLFW_PRESS;
        boolean space = GLFW.glfwGetKey(window, GLFW.GLFW_KEY_SPACE) == GLFW.GLFW_PRESS;

        int cell = sc("keystrokes", 18), gap = sc("keystrokes", 2);
        int gridW = cell * 3 + gap * 2;
        int gridH = (cell + gap) * 3 + cell;

        Widget wd = place("keystrokes", sc("keystrokes", gridW + 2), sc("keystrokes", gridH + 2), 6, sh - gridH - 8);
        int x = (int) wd.cx + 1, y = (int) wd.cy + 1;

        key(ctx, mc.textRenderer, x + cell + gap, y, cell, cell, "W", w);
        key(ctx, mc.textRenderer, x, y + cell + gap, cell, cell, "A", a);
        key(ctx, mc.textRenderer, x + cell + gap, y + cell + gap, cell, cell, "S", s);
        key(ctx, mc.textRenderer, x + (cell + gap) * 2, y + cell + gap, cell, cell, "D", d);
        int mw = (gridW - gap) / 2;
        key(ctx, mc.textRenderer, x, y + (cell + gap) * 2, mw, cell, "ЛКМ " + leftClicks.size(), prevLMB);
        key(ctx, mc.textRenderer, x + mw + gap, y + (cell + gap) * 2, mw, cell, "ПКМ " + rightClicks.size(), prevRMB);
        key(ctx, mc.textRenderer, x, y + (cell + gap) * 3, gridW, cell, "ПРОБЕЛ", space);
    }

    private static void key(DrawContext ctx, TextRenderer tr, int x, int yy, int w, int h, String text, boolean on) {
        // 1.0.14: контуры клавиш тоже в цвете темы
        ctx.fill(x - 1, yy - 1, x + w + 1, yy + h + 1,
                on ? accent() : (accent() & 0x00FFFFFF) | 0x40000000);
        ctx.fill(x, yy, x + w, yy + h, on ? C_KEY_ON : C_KEY_OFF);
        int color = on ? accent() : C_DIM;
        textC(ctx, tr, text, x + w / 2, yy + (h - 8) / 2, color);
    }

    // ================= Броня + предметы в руках =================
    private static void drawArmor(DrawContext ctx, MinecraftClient mc, int sw, int sh) {
        ItemStack[] slots = new ItemStack[]{
                mc.player.getEquippedStack(EquipmentSlot.HEAD),
                mc.player.getEquippedStack(EquipmentSlot.CHEST),
                mc.player.getEquippedStack(EquipmentSlot.LEGS),
                mc.player.getEquippedStack(EquipmentSlot.FEET),
                mc.player.getMainHandStack(),
                mc.player.getOffHandStack()
        };
        boolean any = false;
        for (ItemStack st : slots) if (st != null && !st.isEmpty()) { any = true; break; }
        if (!any) return;

        int cell = (int) Math.round(17 * Math.max(1.0, VertexCore.CONFIG.scale("armor"))), pad = 1; // иконки 16px — меньше 1.0 не сжимаем
        int w = slots.length * (cell + pad * 2) + 6, h = (int) Math.round(24 * Math.max(1.0, VertexCore.CONFIG.scale("armor")));
        Widget wd = place("armor", w, h, (sw - w) / 2, sh - 84);
        int x = (int) wd.cx, y = (int) wd.cy;
        panel(ctx, x, y, w, h, hover(wd));

        for (int i = 0; i < slots.length; i++) {
            ItemStack st = slots[i];
            int ix = x + 3 + i * (cell + pad * 2), iy = y + 3;
            ctx.fill(ix - 1, iy - 1, ix + 17, iy + 17, C_FILL); // 1.0.14: прозрачный слот
            try {
                if (st != null && !st.isEmpty()) {
                    ctx.drawItem(st, ix, iy, 0);
                    int max = st.getMaxDamage();
                    if (max > 0 && st.getDamage() > 0) {
                        float frac = 1f - (float) st.getDamage() / (float) max;
                        int bw = cell;
                        ctx.fill(ix, iy + 17, ix + bw, iy + 19, C_BG);
                        int col = frac > 0.5f ? accent() : (frac > 0.2f ? 0xFFFFC24B : C_BAD);
                        ctx.fill(ix, iy + 17, ix + (int) (bw * frac), iy + 19, col);
                    }
                }
            } catch (Throwable t) {
                logErr(t);
            }
        }
    }

    // ================= Эффекты зелий =================
    private static void drawEffects(DrawContext ctx, MinecraftClient mc, int right, int top) {
        TextRenderer tr = mc.textRenderer;
        // собираем строки
        java.util.ArrayList<String> lines = new java.util.ArrayList<>();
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
            lines.add(name + ampStr + time);
        }
        if (lines.isEmpty()) return;

        int wmax = 0;
        for (String s : lines) wmax = Math.max(wmax, tr.getWidth(s));
        int w = sc("effects", wmax + 10);
        int step = sc("effects", 10), h = lines.size() * step + 6;

        Widget wd = place("effects", w, h, right - w, top);
        int x = (int) wd.cx, y = (int) wd.cy;
        panel(ctx, x, y, w, h, hover(wd));
        int yy = y + 3;
        for (String s : lines) {
            textL(ctx, tr, s, x + 5, yy, C_TEXT);
            yy += step;
        }
    }

    // ================= drag панелей =================
    private static void handleDrag() {
        try {
            updateMouse();
            boolean l = GLFW.glfwGetMouseButton(window, GLFW.GLFW_MOUSE_BUTTON_LEFT) == GLFW.GLFW_PRESS;

            if (l && !prevDragLMB && dragId == null && !insideMenu(mouseX, mouseY)) {
                // нажатие на панель — начинаем drag
                for (Widget wd : widgets.values()) {
                    if (wd.w > 0 && mouseX >= wd.cx && mouseX < wd.cx + wd.w
                            && mouseY >= wd.cy && mouseY < wd.cy + wd.h) {
                        dragId = wd.id;
                        dragDX = (int) (mouseX - wd.cx);
                        dragDY = (int) (mouseY - wd.cy);
                        break;
                    }
                }
            }
            if (dragId != null) {
                Widget wd = widgets.get(dragId);
                if (wd != null && l) {
                    wd.tx = (int) (mouseX - dragDX);
                    wd.ty = (int) (mouseY - dragDY);
                }
                if (!l) { // отпустили — сохраняем
                    if (wd != null) {
                        VertexCore.CONFIG.positions.put(dragId, new int[]{wd.tx, wd.ty});
                        VertexCore.CONFIG.save();
                    }
                    dragId = null;
                }
            }
            prevDragLMB = l;
        } catch (Throwable t) {
            logErr(t);
        }
    }

    // ================= меню (правый Shift), 2 колонки =================
    private static void handleMenuKey(MinecraftClient mc) {
        boolean now = GLFW.glfwGetKey(window, GLFW.GLFW_KEY_RIGHT_SHIFT) == GLFW.GLFW_PRESS;
        if (now && !prevRShift && !(mc.currentScreen instanceof VcMenuScreen)) {
            mc.setScreen(new VcMenuScreen());
        }
        prevRShift = now;
    }

    private static boolean insideMenu(double mx, double my) {
        return menuOpen && VcMenuScreen.isInsideMenuPanel(mx, my);
    }

    static void toggle(int i) {
        String id = Config.IDS[i];
        VertexCore.CONFIG.set(id, !VertexCore.CONFIG.get(id));
        VertexCore.CONFIG.save();
    }

    static String menuLabel(int i) {
        switch (Config.IDS[i]) {
            case "keystrokes": return "Клавиши + CPS";
            case "fps": return "FPS";
            case "ping": return "Пинг";
            case "server": return "Сервер (IP)";
            case "memory": return "ОЗУ";
            case "clock": return "Часы";
            case "direction": return "Компас";
            case "speed": return "Скорость";
            case "reach": return "Дистанция";
            case "combo": return "Комбо-счётчик";
            case "tnt": return "TNT таймер";
            case "waila": return "WAILA (цель)";
            case "armor": return "Броня и руки";
            case "saturation": return "Насыщение";
            case "coords": return "Координаты";
            case "effects": return "Эффекты зелий";
            case "toggleSprint": return "Всегда бег";
            case "toggleSneak": return "Залипание Shift";
            case "fullbright": return "Полная яркость";
            case "critParticles": return "Частицы при ударе";
            case "pet": return "Питомец (за курсором)";
        }
        return "?";
    }

    static String widgetLabel(String id) {
        if (id.equals("toggleSprint")) return menuLabel(Config.IDS.length - 4);
        for (int i = 0; i < Config.IDS.length; i++) {
            if (Config.IDS[i].equals(id)) return menuLabel(i);
        }
        return "?";
    }

    // ================= ToggleSneak (залипание приседания) =================
    private static boolean sneakOn = false;
    private static boolean prevSneakKey = false;

    private static void handleToggleSneak(MinecraftClient mc) {
        if (mc.player == null || mc.currentScreen != null) { sneakOn = false; prevSneakKey = false; return; }
        try {
            boolean key = GLFW.glfwGetKey(window, GLFW.GLFW_KEY_LEFT_SHIFT) == GLFW.GLFW_PRESS;
            if (VertexCore.CONFIG.toggleSneak) {
                if (key && !prevSneakKey) {
                    sneakOn = !sneakOn;
                    mc.player.setSneaking(sneakOn); // method_5660 (Z)V — стабилен
                }
            } else if (sneakOn) {
                sneakOn = false;
                mc.player.setSneaking(false);
            }
            prevSneakKey = key;
        } catch (Throwable t) {
            logErr(t);
        }
    }

    // ================= Fullbright (гамма 16) =================
    // ВАЖНО: ваниль валидирует SimpleOption.setValue — гамма жёстко 0.0..1.0,
    // значение 16 отбрасывается (в лог: "Illegal option value 16.0 for Яркость")
    // и сбрасывается в дефолт. Поэтому пишем напрямую в поле value
    // (field_37868, Ljava/lang/Object; — идентично в 1.21.1 и 1.21.11) через рефлексию
    // по intermediary-имени, как делает Gamma Utils. Работает независимо от валидатора.
    private static boolean wasFullbright = false;
    private static long lastGammaSet = 0;
    private static double savedGamma = 1.0;
    private static java.lang.reflect.Field gammaField;

    private static void handleFullbright(MinecraftClient mc) {
        try {
            boolean on = VertexCore.CONFIG.fullbright;
            long now = System.currentTimeMillis();
            if (on && !wasFullbright) {
                setGammaRaw(mc, 16.0, true); // запоминаем исходную гамму игрока
                wasFullbright = true;
                lastGammaSet = now;
            } else if (on && now - lastGammaSet > 3000) {
                setGammaRaw(mc, 16.0, false); // повтор, если ваниль/настройки сбросили
            } else if (!on && wasFullbright) {
                setGammaRaw(mc, savedGamma, false);
                wasFullbright = false;
            }
        } catch (Throwable t) {
            logErr(t);
        }
    }

    private static void setGammaRaw(MinecraftClient mc, double v, boolean remember) {
        try {
            Object opt = mc.options.getGamma();
            if (opt == null) return;
            if (gammaField == null) {
                gammaField = opt.getClass().getDeclaredField("field_37868");
                gammaField.setAccessible(true);
            }
            if (remember) {
                Object cur = gammaField.get(opt);
                if (cur instanceof Number n) savedGamma = n.doubleValue();
            }
            gammaField.set(opt, v);
            lastGammaSet = System.currentTimeMillis();
        } catch (Throwable t) {
            logErr(t);
        }
    }

    // ================= ToggleSprint =================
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

    // ================= CPS =================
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

    // ================= текстовые примитивы =================

    /** центрируем в точку cx (версия-иммунная замена drawTextWithShadow) */
    static void textC(DrawContext ctx, TextRenderer tr, String s, int cx, int y, int color) {
        ctx.drawCenteredTextWithShadow(tr, Text.literal(s), cx, y, color);
    }

    /** «левое» выравнивание: рисуем центрированным в left + width/2 */
    static void textL(DrawContext ctx, TextRenderer tr, String s, int left, int y, int color) {
        textC(ctx, tr, s, left + tr.getWidth(s) / 2, y, color);
    }

    /** «правое» выравнивание */
    static void textR(DrawContext ctx, TextRenderer tr, String s, int right, int y, int color) {
        textC(ctx, tr, s, right - tr.getWidth(s) / 2, y, color);
    }

    static void updateMouse() {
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

    private static String roman(int n) {
        String[] r = {"I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X"};
        return n >= 1 && n <= r.length ? r[n - 1] : String.valueOf(n);
    }
}
