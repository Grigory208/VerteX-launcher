package ru.vertex.jarvis.mixin;

import net.minecraft.client.network.ClientPlayNetworkHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import ru.vertex.jarvis.JarvisHud;

/**
 * 0.11.0: /джарвис &lt;вопрос&gt; — прямой вопрос сэра, перехват ДО отправки на сервер.
 *
 * Точка: ClientPlayNetworkHandler.sendChatCommand (method_45730, (Ljava/lang/String;)V).
 * Верифицировано сканом constant pool обоих клиентских jar: ванильный ChatScreen
 * вызывает его в 1.21.1 (official 'c') и в 1.21.11 (official 'd') — intermediary
 * одинаковый. Ванильный ChatScreen передаёт команду БЕЗ ведущего слэша.
 *
 * defaultRequire=0: если в какой-то версии точка переедет — миксин тихо отключится,
 * команда уйдёт на сервер и получит «неизвестная команда» (не страшно, не бан).
 */
@Mixin(ClientPlayNetworkHandler.class)
public abstract class ChatCommandMixin {

    @Inject(method = "sendChatCommand", at = @At("HEAD"), cancellable = true)
    private void jarvis$ask(String command, CallbackInfo ci) {
        if (command == null) return;
        String c = command.trim();
        String lower = c.toLowerCase();
        if (!(lower.equals("джарвис") || lower.startsWith("джарвис "))) return;
        ci.cancel(); // сервер ничего не увидит
        String question = c.length() > 7 ? c.substring(7).trim() : "";
        JarvisHud.onAsk(question);
    }
}
