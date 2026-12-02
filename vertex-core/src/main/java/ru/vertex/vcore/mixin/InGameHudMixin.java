package ru.vertex.vcore.mixin;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.hud.InGameHud;
import net.minecraft.client.render.RenderTickCounter;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import ru.vertex.vcore.HudRenderer;

/**
 * Единственная точка входа в рендер: хвост InGameHud.render (method_1753),
 * сигнатура (DrawContext, RenderTickCounter) одинакова в 1.21.1 и 1.21.11.
 * Отсюда рисуются все оверлеи, опрашиваются клавиши/мышь (LWJGL GLFW напрямую)
 * и открывается меню на правый Shift. defaultRequire=0 — не роняем игру.
 */
@Mixin(InGameHud.class)
public abstract class InGameHudMixin {

    @Inject(method = "render", at = @At("TAIL"))
    private void vcore$hud(DrawContext ctx, RenderTickCounter tickCounter, CallbackInfo ci) {
        HudRenderer.onHud(ctx, MinecraftClient.getInstance());
    }
}
