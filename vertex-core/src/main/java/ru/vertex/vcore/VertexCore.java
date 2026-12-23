package ru.vertex.vcore;

import net.fabricmc.api.ClientModInitializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * VertexCore — скрытый клиентский мод лаунчера VerteX: лунар-фичи
 * (RShift-меню, Keystrokes/CPS, FPS, координаты, эффекты, ToggleSprint).
 * Грузится лаунчером через -Dfabric.addMods, в mods/ отсутствует.
 */
public class VertexCore implements ClientModInitializer {
    public static final Logger LOGGER = LoggerFactory.getLogger("vcore");
    public static final Config CONFIG = new Config();

    @Override
    public void onInitializeClient() {
        CONFIG.load();
        BedTutor3D.init(); // 3D-подсветка (fabric-api, опционально; без него — 2D-фоллбэк)
        JarvisHolo.init(); // 3D-голограмма Джарвиса (только при моде VertexJarvis)
        LOGGER.info("[vcore] готов: меню — правый Shift в игре.");
    }
}
