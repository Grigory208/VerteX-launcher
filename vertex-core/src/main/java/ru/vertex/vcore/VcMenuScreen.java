package ru.vertex.vcore;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.text.Text;

/**
 * Меню на правый Shift: тумблеры лунар-фич.
 * Собирается в init() БЕЗ аргументов (method_25426 — стабилен;
 * перегрузка init(MinecraftClient,int,int) в 1.21.11 сменила форму).
 */
public class VcMenuScreen extends Screen {

    private record Toggle(String label, java.util.function.Consumer<Config> flip, java.util.function.Function<Config, Boolean> get) {}

    private static final Toggle[] TOGGLES = {
            new Toggle("Keystrokes (WASD + CPS)", c -> c.keystrokes = !c.keystrokes, c -> c.keystrokes),
            new Toggle("FPS", c -> c.fps = !c.fps, c -> c.fps),
            new Toggle("Координаты", c -> c.coords = !c.coords, c -> c.coords),
            new Toggle("Эффекты зелий", c -> c.effects = !c.effects, c -> c.effects),
            new Toggle("Всегда бег (ToggleSprint)", c -> c.toggleSprint = !c.toggleSprint, c -> c.toggleSprint),
    };

    public VcMenuScreen() {
        super(Text.literal("VerteX Core"));
    }

    @Override
    protected void init() {
        int cx = this.width / 2;
        int y = Math.max(30, this.height / 2 - TOGGLES.length * 12 - 20);
        for (Toggle t : TOGGLES) {
            ButtonWidget btn = ButtonWidget.builder(Text.literal(label(t)), b -> {
                        t.flip().accept(VertexCore.CONFIG);
                        VertexCore.CONFIG.save();
                        b.setMessage(Text.literal(label(t)));
                    })
                    .dimensions(cx - 110, y, 220, 20)
                    .build();
            addDrawableChild(btn);
            y += 24;
        }
        addDrawableChild(ButtonWidget.builder(Text.literal("Готово"), b -> close())
                .dimensions(cx - 110, y + 8, 220, 20)
                .build());
    }

    private static String label(Toggle t) {
        return t.label() + ": " + (t.get().apply(VertexCore.CONFIG) ? "\u0412\u041A\u041B" : "\u0412\u042B\u041A\u041B");
    }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        ctx.fill(0, 0, this.width, this.height, 0x88000000);
        ctx.drawCenteredTextWithShadow(
                MinecraftClient.getInstance().textRenderer, this.title,
                this.width / 2, Math.max(12, this.height / 2 - TOGGLES.length * 12 - 40), 0xFFFFFFFF);
        super.render(ctx, mouseX, mouseY, delta);
    }

    @Override
    public boolean shouldPause() {
        return false;
    }
}
