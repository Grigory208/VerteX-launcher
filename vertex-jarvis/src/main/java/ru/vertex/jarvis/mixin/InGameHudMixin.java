package ru.vertex.jarvis.mixin;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.hud.InGameHud;
import net.minecraft.client.render.RenderTickCounter;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import ru.vertex.jarvis.JarvisHud;

/**
 * Точка входа в рендер: хвост InGameHud.render (метод render (DrawContext, RenderTickCounter))
 * — сигнатура одинакова в 1.21.1 и 1.21.11. defaultRequire=0 — не роняем игру.
 */
@Mixin(InGameHud.class)
public abstract class InGameHudMixin {

    @Inject(method = "render", at = @At("TAIL"))
    private void jarvis$hud(DrawContext ctx, RenderTickCounter tickCounter, CallbackInfo ci) {
        JarvisHud.onHud(ctx, MinecraftClient.getInstance());
    }
}
