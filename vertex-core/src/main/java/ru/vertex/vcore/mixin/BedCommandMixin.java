package ru.vertex.vcore.mixin;

import net.minecraft.client.network.ClientPlayNetworkHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import ru.vertex.vcore.BedTutor;

/**
 * 1.0.11: /бедварс — самоучитель, перехват ДО отправки на сервер.
 *
 * Точка: ClientPlayNetworkHandler.sendChatCommand (method_45730, (Ljava/lang/String;)V) —
 * та же, что у jarvis-овского ChatCommandMixin (/джарвис): ванильный ChatScreen вызывает
 * её в 1.21.1 и 1.21.11, intermediary одинаковый (проверено сканом constant pool обоих
 * client-jar). Команда передаётся БЕЗ ведущего слэша. Сервер ничего не видит.
 *
 * defaultRequire=0: если точка переедет — миксин тихо отключится, команда уйдёт на
 * сервер и получит «неизвестная команда» (не страшно).
 */
@Mixin(ClientPlayNetworkHandler.class)
public abstract class BedCommandMixin {

    @Inject(method = "sendChatCommand", at = @At("HEAD"), cancellable = true)
    private void vcore$bedwars(String command, CallbackInfo ci) {
        if (command == null) return;
        String c = command.trim();
        String lower = c.toLowerCase();
        if (!(lower.equals("бедварс") || lower.startsWith("бедварс "))) return;
        ci.cancel(); // сервер ничего не увидит
        String args = c.length() > 8 ? c.substring(8).trim() : "";
        BedTutor.command(args);
    }
}
