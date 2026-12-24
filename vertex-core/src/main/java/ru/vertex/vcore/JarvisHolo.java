package ru.vertex.vcore;

import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.RenderLayers;
import net.minecraft.client.render.VertexConsumer;

/**
 * JarvisHolo — 3D-сфера-компаньон Джарвиса в мире (MC 1.21.11), vcore 1.0.14.
 *
 * <p>Настоящая 3D-сфера (полая воксельная оболочка + пульсирующее ядро), которая СЛЕДУЕТ
 * за игроком: цель — у левого плеча (как у старого 2D-шара из vertexjarvis), догоняет
 * инерционно (lerp 0.08/кадр — «живой» компаньон, отстаёт при беге), парит с лёгким бобом.
 * Цвет оболочки — акцент темы VertexCore (вкладка «Вид»), ядро — белое, пульсирует.
 *
 * <p>Техника та же, что в BedTutor3D: fabric-api WorldRenderEvents.BEFORE_TRANSLUCENT,
 * слой debugFilledBox, вершины относительно камеры. Пока сфера жива, каждый кадр
 * обновляется системное свойство vertex.holo3d (метка времени) — мод vertexjarvis
 * (0.12.8+) по нему прячет свой плоский 2D-шар, чтобы не было «двух Джарвисов».
 *
 * <p>Без мода VertexJarvis или fabric-api не регистрируется вовсе; тумблер —
 * вкладка «Джарвис» → «3D-сфера в мире».
 */
public final class JarvisHolo {
    private JarvisHolo() {}

    private static volatile boolean registered = false;
    private static volatile long lastDrawNanos = 0L;
    private static final double[] CAM = new double[3]; // позиция камеры текущего кадра (render-поток)

    // инерционная позиция сферы (lerp) — NaN = ещё не инициализирована
    private static double sx = Double.NaN, sy, sz;

    /** Радиус сферы в блоках (диаметр ~0.68 — как старый 2D-шар 0.55, чуть больше для объёма). */
    private static final double R = 0.34;
    /** Размер вокселя оболочки. */
    private static final double VOX = 0.085;

    // порядок граней куба: 8 углов, бит 0 = +X, бит 1 = +Y, бит 2 = +Z
    private static final int[] FACES = {
            0, 1, 3, 2,   // -Z
            5, 4, 6, 7,   // +Z
            4, 0, 2, 6,   // -X
            1, 5, 7, 3,   // +X
            2, 3, 7, 6,   // +Y
            4, 5, 1, 0    // -Y
    };

    /**
     * Оболочка сферы: офсеты вокселей {dx, dy, dz} от центра (в блоках).
     * Считается один раз при загрузке класса — в кадре ноль аллокаций геометрии.
     */
    private static final double[][] SHELL = buildShell();

    private static double[][] buildShell() {
        int n = (int) Math.ceil(R / VOX) + 1;
        double rMin = R - VOX * 1.05, rMax = R;
        java.util.ArrayList<double[]> list = new java.util.ArrayList<>();
        for (int i = -n; i <= n; i++)
            for (int j = -n; j <= n; j++)
                for (int k = -n; k <= n; k++) {
                    double d = Math.sqrt(i * i + j * j + k * k) * VOX;
                    if (d >= rMin && d <= rMax) list.add(new double[]{i * VOX, j * VOX, k * VOX});
                }
        return list.toArray(new double[0][]);
    }

    /** вызывается один раз из VertexCore.onInitializeClient. */
    static void init() {
        try {
            if (!JarvisSettings.available()) return; // нет мода Джарвиса — нет сферы
            WorldRenderEvents.BEFORE_TRANSLUCENT.register(JarvisHolo::onRender);
            registered = true;
            VertexCore.LOGGER.info("[vcore] 3D-сфера Джарвиса активна (тумблер: меню → Джарвис).");
        } catch (Throwable t) {
            VertexCore.LOGGER.info("[vcore] 3D-сфера Джарвиса недоступна: " + t);
        }
    }

    /** ивент рендера мира жив? (диагностика, как у BedTutor3D) */
    public static boolean working() {
        return registered && System.nanoTime() - lastDrawNanos < 500_000_000L;
    }

    /** Жива ли 3D-сфера прямо сейчас — читает vertexjarvis (через системное свойство, без классов). */
    public static boolean aliveForCompanion() {
        try {
            String v = System.getProperty("vertex.holo3d");
            return v != null && System.currentTimeMillis() - Long.parseLong(v) < 600;
        } catch (Throwable t) {
            return false;
        }
    }

    private static void onRender(WorldRenderContext ctx) {
        lastDrawNanos = System.nanoTime();
        try {
            if (!JarvisSettings.holoFlag) return;
            MinecraftClient mc = MinecraftClient.getInstance();
            if (mc.player == null || mc.world == null) return;
            var cam = ctx.worldState().cameraRenderState.pos;
            CAM[0] = cam.x; CAM[1] = cam.y; CAM[2] = cam.z;

            // метка для vertexjarvis: 2D-шар прячет себя, пока 3D-сфера жива
            System.setProperty("vertex.holo3d", Long.toString(System.currentTimeMillis()));

            long t = System.currentTimeMillis();
            double yaw = Math.toRadians(mc.player.getYaw());
            double bob = Math.sin(t * Math.PI * 2.0 / 1600.0) * 0.10;           // парение
            double pulse = 0.5 + 0.5 * Math.sin(t * Math.PI * 2.0 / 2400.0);    // «дыхание»

            // ЦЕЛЬ: у левого плеча игрока (yaw-относительно), чуть впереди — как старый 2D-шар
            double fx = -Math.sin(yaw), fz = Math.cos(yaw);   // вперёд
            double rX = -Math.cos(yaw), rZ = -Math.sin(yaw);  // вправо
            double tx = mc.player.getX() - rX * 1.05 + fx * 0.4;
            double ty = mc.player.getY() + 1.6 + bob;
            double tz = mc.player.getZ() - rZ * 1.05 + fz * 0.4;

            // инерционное следование: сфера «догоняет» цель (lerp 0.08 — как в 2D-шаре)
            if (Double.isNaN(sx)) { sx = tx; sy = ty; sz = tz; }
            sx += (tx - sx) * 0.08;
            sy += (ty - sy) * 0.08;
            sz += (tz - sz) * 0.08;

            VertexConsumer vc = ctx.consumers().getBuffer(RenderLayers.debugFilledBox());

            // оболочка — цвет темы (акцент VertexCore), альфа дышит
            int accent = HudRenderer.accent() & 0x00FFFFFF;
            int shellA = 0x48 + (int) (pulse * 0x28);        // 0x48..0x70
            int shell = (shellA << 24) | accent;
            for (double[] o : SHELL) {
                cube(vc, sx + o[0], sy + o[1], sz + o[2], VOX * 0.52, shell);
            }

            // ядро — белое, пульсирует
            double coreR = R * 0.34 + pulse * R * 0.10;
            int coreA = 0x60 + (int) (pulse * 0x70);
            cube(vc, sx, sy, sz, coreR, (coreA << 24) | 0xFFFFFF);
        } catch (Throwable t) {
            HudRenderer.logErr(t);
        }
    }

    /** Осевой куб: центр в мировых координатах, полуразмер h, цвет argb. Вершины — относительно камеры. */
    private static void cube(VertexConsumer vc, double cx, double cy, double cz, double h, int argb) {
        double[] X = new double[8], Y = new double[8], Z = new double[8];
        for (int i = 0; i < 8; i++) {
            X[i] = cx + ((i & 1) != 0 ? h : -h) - CAM[0];
            Y[i] = cy + ((i & 2) != 0 ? h : -h) - CAM[1];
            Z[i] = cz + ((i & 4) != 0 ? h : -h) - CAM[2];
        }
        for (int f = 0; f < FACES.length; f += 4) {
            for (int k = 0; k < 4; k++) {
                int i = FACES[f + k];
                vc.vertex((float) X[i], (float) Y[i], (float) Z[i]).color(argb);
            }
        }
    }
}
