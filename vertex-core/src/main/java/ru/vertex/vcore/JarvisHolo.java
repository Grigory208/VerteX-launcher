package ru.vertex.vcore;

import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.RenderLayers;
import net.minecraft.client.render.VertexConsumer;

/**
 * JarvisHolo — 3D-голограмма Джарвиса в мире (MC 1.21.11).
 *
 * <p>Парящий дроид-компаньон из полупрозрачных воксель-боксов: кольцо-платформа,
 * корпус, ядро, голова с глазами, антенна, руки. Собран из ориентированных
 * боксов (поворот вокруг Y по yaw игрока), парит справа-спереди на уровне
 * груди — видно краем экрана в первом лице и целиком в F5.
 *
 * <p>Техника та же, что в BedTutor3D: fabric-api WorldRenderEvents.BEFORE_TRANSLUCENT,
 * слой debugFilledBox, координаты вершин относительно камеры — голограмма стоит
 * в мире, а не «приклеена» к экрану. Без мода VertexJarvis или fabric-api не
 * регистрируется вовсе; тумблер — вкладка «Джарвис» → «Голограмма в мире».
 *
 * <p>Честные ограничения: анимация — парение + пульс (связи с речью Джарвиса
 * нет: моды не связаны классами, а читать чужой чат каждый кадр дорого).
 */
public final class JarvisHolo {
    private JarvisHolo() {}

    private static volatile boolean registered = false;
    private static volatile long lastDrawNanos = 0L;
    private static final double[] CAM = new double[3]; // позиция камеры текущего кадра (render-поток)

    // порядок граней OBB: 8 углов, бит 0 = +X(вправо), бит 1 = +Y(вверх), бит 2 = +Z(вперёд)
    private static final int[] FACES = {
            0, 1, 3, 2,   // -Z
            5, 4, 6, 7,   // +Z
            4, 0, 2, 6,   // -X
            1, 5, 7, 3,   // +X
            2, 3, 7, 6,   // +Y
            4, 5, 1, 0    // -Y
    };

    /** вызывается один раз из VertexCore.onInitializeClient. */
    static void init() {
        try {
            if (!JarvisSettings.available()) return; // нет мода Джарвиса — нет голограммы
            WorldRenderEvents.BEFORE_TRANSLUCENT.register(JarvisHolo::onRender);
            registered = true;
            VertexCore.LOGGER.info("[vcore] 3D-голограмма Джарвиса активна (тумблер: меню → Джарвис).");
        } catch (Throwable t) {
            VertexCore.LOGGER.info("[vcore] голограмма Джарвиса недоступна: " + t);
        }
    }

    /** ивент рендера мира живой? (диагностика, как у BedTutor3D) */
    public static boolean working() {
        return registered && System.nanoTime() - lastDrawNanos < 500_000_000L;
    }

    private static void onRender(WorldRenderContext ctx) {
        lastDrawNanos = System.nanoTime();
        try {
            if (!JarvisSettings.holoFlag) return;
            MinecraftClient mc = MinecraftClient.getInstance();
            if (mc.player == null || mc.world == null) return;
            var cam = ctx.worldState().cameraRenderState.pos;
            CAM[0] = cam.x; CAM[1] = cam.y; CAM[2] = cam.z;
            var eye = mc.player.getEyePos();
            double yaw = Math.toRadians(mc.player.getYaw());
            long t = System.currentTimeMillis();
            double bob = Math.sin(t * Math.PI * 2.0 / 1600.0) * 0.06;          // парение
            double pulse = 0.5 + 0.5 * Math.sin(t * Math.PI * 2.0 / 2400.0);   // «дыхание» ядра

            // якорь: справа-спереди, уровень груди (eye.y-0.35)
            double ax = eye.x + (-Math.sin(yaw)) * 1.3 + (-Math.cos(yaw)) * 1.05;
            double ay = eye.y - 0.35 + bob;
            double az = eye.z + Math.cos(yaw) * 1.3 + (-Math.sin(yaw)) * 1.05;
            double[] a = {ax, ay, az};

            VertexConsumer vc = ctx.consumers().getBuffer(RenderLayers.debugFilledBox());

            int eyeA = 0x90 + (int) (pulse * 0x50);          // глаза мигают
            int coreA = 0x50 + (int) (pulse * 0x70);         // ядро пульсирует
            int tipA = 0x70 + (int) (pulse * 0x60);          // кончик антенны

            part(vc, yaw, a, 0.00, 0.02, 0.00, 0.42, 0.015, 0.42, 0x2A6FD7FF);              // кольцо
            part(vc, yaw, a, 0.00, 0.55, 0.00, 0.20, 0.17, 0.12, 0x456FD7FF);              // корпус
            part(vc, yaw, a, 0.00, 0.58, 0.115, 0.055, 0.055, 0.02, (coreA << 24) | 0xFFD54F); // ядро
            part(vc, yaw, a, 0.00, 0.88, 0.00, 0.13, 0.11, 0.11, 0x556FD7FF);              // голова
            part(vc, yaw, a, -0.055, 0.90, 0.105, 0.03, 0.025, 0.015, (eyeA << 24) | 0xFFFFFF); // глаз L
            part(vc, yaw, a, 0.055, 0.90, 0.105, 0.03, 0.025, 0.015, (eyeA << 24) | 0xFFFFFF);  // глаз R
            part(vc, yaw, a, 0.00, 1.06, 0.00, 0.015, 0.07, 0.015, 0x606FD7FF);            // антенна
            part(vc, yaw, a, 0.00, 1.15, 0.00, 0.028, 0.028, 0.028, (tipA << 24) | 0xFFD54F);   // кончик
            part(vc, yaw, a, -0.26, 0.58, 0.00, 0.045, 0.14, 0.045, 0x386FD7FF);           // рука L
            part(vc, yaw, a, 0.26, 0.58, 0.00, 0.045, 0.14, 0.045, 0x386FD7FF);            // рука R
        } catch (Throwable t) {
            HudRenderer.logErr(t);
        }
    }

    /**
     * Ориентированный бокс: центр (rx,ry,rz) в локальных осях голограммы
     * (вправо/вверх/вперёд, повёрнутых по yaw), полуразмеры (hx,hy,hz).
     */
    private static void part(VertexConsumer vc, double yaw, double[] a,
                             double rx, double ry, double rz,
                             double hx, double hy, double hz, int argb) {
        double fx = -Math.sin(yaw), fz = Math.cos(yaw);   // вперёд
        double rX = -Math.cos(yaw), rZ = -Math.sin(yaw);  // вправо
        double cxw = a[0] + rX * rx + fx * rz;
        double cyw = a[1] + ry;
        double czw = a[2] + rZ * rx + fz * rz;
        double[] X = new double[8], Y = new double[8], Z = new double[8];
        for (int i = 0; i < 8; i++) {
            double sx = ((i & 1) != 0 ? hx : -hx);
            double sy = ((i & 2) != 0 ? hy : -hy);
            double sz = ((i & 4) != 0 ? hz : -hz);
            X[i] = cxw + rX * sx + fx * sz - CAM[0];
            Y[i] = cyw + sy - CAM[1];
            Z[i] = czw + rZ * sx + fz * sz - CAM[2];
        }
        for (int f = 0; f < FACES.length; f += 4) {
            for (int k = 0; k < 4; k++) {
                int i = FACES[f + k];
                vc.vertex((float) X[i], (float) Y[i], (float) Z[i]).color(argb);
            }
        }
    }
}
