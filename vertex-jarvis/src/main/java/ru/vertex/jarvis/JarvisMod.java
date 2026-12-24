package ru.vertex.jarvis;

import net.fabricmc.api.ClientModInitializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * VertexJarvis — мод-компаньон лаунчера VerteX: летящий шар-ассистент (как в PyGame-версии),
 * озвучка через ванильного диктора, реплики и команды.
 * Грузится лаунчером через -Dfabric.addMods, в mods/ отсутствует.
 */
public class JarvisMod implements ClientModInitializer {
    public static final Logger LOGGER = LoggerFactory.getLogger("vertexjarvis");
    public static final JarvisConfig CONFIG = new JarvisConfig();

    @Override
    public void onInitializeClient() {
        CONFIG.load();
        JarvisMemory.load(); // 0.12.0: постоянная память (заметки сэра + телеметрия)
        JarvisAlerts.start(); // 0.12.5: тревоги UA (сам проверит aiRegion/aiAlerts/язык)
        JarvisConfigWatcher.start(); // 0.12.6: настройки из меню VertexCore подхватываются на лету
        LOGGER.info("[vertexjarvis] готов: J — доклад, /джарвис — вопрос.");
    }
}
