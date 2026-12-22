package ru.vertex.vcore;

import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.RenderLayers;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.util.math.BlockPos;

/**
 * BedTutor3D — настоящая 3D-подсветка защиты кровати (MC 1.21.11).
 *
 * <p>Рисует полупрозрачные воксель-кубы 1×1×1 прямо в мире через fabric-api
 * WorldRenderEvents.BEFORE_TRANSLUCENT (слой debugFilledBox). Координаты вершин
 * задаются относительно камеры — так требует контракт VertexConsumerProvider
 * рендера мира, поэтому подсветка «не плывёт» при спринте/поворотах, в отличие
 * от 2D-проекции BedTutor.
 *
 * <p>Ограничения (честно): fabric-api обязателен в рантайме для 3D; без него —
 * фоллбэк на 2D-рамки BedTutor. Если рендер-события не живут (например, Sodium
 * перехватил пайплайн) — working() возвращает false и 2D-фоллбэк включается
 * автоматически, двойной отрисовки нет.
 */
public final class BedTutor3D {
    private BedTutor3D() {}

    private static volatile boolean registered = false;
    private static volatile long lastDrawNanos = 0L;

    /** вызывается один раз из VertexCore.onInitializeClient. */
    static void init() {
        try {
            if (!FabricLoader.getInstance().isModLoaded("fabric-api")) return;
            WorldRenderEvents.BEFORE_TRANSLUCENT.register(BedTutor3D::onBeforeTranslucent);
            registered = true;
            VertexCore.LOGGER.info("[vcore] 3D-подсветка бедварса активна (fabric-api).");
        } catch (Throwable t) {
            VertexCore.LOGGER.info("[vcore] 3D-подсветка недоступна, остаётся 2D-фоллбэк: " + t);
        }
    }

    static boolean registered() { return registered; }

    /** ивент рендера мира живой? нет — BedTutor переключается на 2D-фоллбэк. */
    public static boolean working() {
        return registered && System.nanoTime() - lastDrawNanos < 500_000_000L; // 0.5 с
    }

    private static void onBeforeTranslucent(WorldRenderContext ctx) {
        lastDrawNanos = System.nanoTime();
        try {
            if (!VertexCore.CONFIG.bedGlow || !BedTutor.bedFound || BedTutor.cellN == 0) return;
            var cam = ctx.worldState().cameraRenderState.pos;
            double cx = cam.x, cy = cam.y, cz = cam.z;
            var world = MinecraftClient.getInstance().world;
            var vc = ctx.consumers().getBuffer(RenderLayers.debugFilledBox());
            for (int i = 0; i < BedTutor.cellN; i++) {
                int bx = BedTutor.cellX[i], by = BedTutor.cellY[i], bz = BedTutor.cellZ[i];
                double x0 = bx - cx, y0 = by - cy, z0 = bz - cz;
                double d2 = x0 * x0 + y0 * y0 + z0 * z0;
                if (d2 > 48.0 * 48.0) continue; // дальше 48 блоков не рисуем (как в 2D)
                int argb = switch (BedTutor.cellKind[i]) {
                    case 0 -> 0x50FFD54F;  // пол — жёлтый
                    case 1 -> 0x507CE87C;  // стены — зелёный
                    default -> 0x506FD7FF; // крыша — голубой
                };
                if (world != null) {
                    BlockState st = world.getBlockState(BlockPos.ofFloored(bx, by, bz));
                    if (st != null && !st.isAir()) argb = 0x40B9C4D4; // блок уже стоит — серый
                }
                box(vc, x0, y0, z0, argb);
            }
        } catch (Throwable t) {
            HudRenderer.logErr(t);
        }
    }

    /** воксель-куб 1×1×1: 6 граней × 4 вершины, координаты относительно камеры. */
    private static void box(VertexConsumer vc, double x0, double y0, double z0, int argb) {
        float xa = (float) x0 - 0.001f, ya = (float) y0 - 0.001f, za = (float) z0 - 0.001f;
        float x1 = (float) x0 + 1.002f, y1 = (float) y0 + 1.002f, z1 = (float) z0 + 1.002f;
        quad(vc, xa, ya, za, x1, ya, za, x1, y1, za, xa, y1, za, argb); // front (minZ)
        quad(vc, x1, ya, z1, xa, ya, z1, xa, y1, z1, x1, y1, z1, argb); // back  (maxZ)
        quad(vc, xa, ya, z1, xa, ya, za, xa, y1, za, xa, y1, z1, argb); // left  (minX)
        quad(vc, x1, ya, za, x1, ya, z1, x1, y1, z1, x1, y1, za, argb); // right (maxX)
        quad(vc, xa, y1, za, x1, y1, za, x1, y1, z1, xa, y1, z1, argb); // top   (maxY)
        quad(vc, xa, ya, z1, x1, ya, z1, x1, ya, za, xa, ya, za, argb); // bottom(minY)
    }

    private static void quad(VertexConsumer vc, float ax, float ay, float az,
                             float bx, float by, float bz, float cx, float cy, float cz,
                             float dx, float dy, float dz, int argb) {
        vc.vertex(ax, ay, az).color(argb);
        vc.vertex(bx, by, bz).color(argb);
        vc.vertex(cx, cy, cz).color(argb);
        vc.vertex(dx, dy, dz).color(argb);
    }
}
