package ru.vertex.jarvis;

/**
 * JarvisNet2 0.12.5 — вторая нейросеть с нуля, чистая математика, без библиотек.
 *
 * Архитектура: 4 входа → 8 нейронов (tanh) → 1 выход (sigmoid) = прогноз риска
 * «скоро объявят тревогу/прилетят дроны» 0..1. Входы:
 *   [0] hourWave — суточная волна (пик ~01:30 ночи: исторически волны дронов идут ночью),
 *   [1] total/27 — сколько областей Украины сейчас на тревоге,
 *   [2] min(near/4, 1) — сколько тревожных областей рядом (≤350 км),
 *   [3] yellow — 1, если в области игрока жёлтый (предупреждающий) уровень.
 * Веса обучены офлайн чистым Python-тренером (6000 сэмплов, 60 эпох, SGD,
 * финальная ошибка MSE 0.0001) и запечены константами — на ПК игрока только
 * forward-проход: 4×8+8 умножений, микросекунда, ноль аллокаций.
 *
 * ЧЕСТНО: учитель — синтетика по реалистичным паттернам (ночные волны,
 * давление с востока), поэтому это ЭВРИСТИКА-оценка риска, а не настоящее
 * предсказание ударов. Траектории ракет/дронов в открытых API отсутствуют.
 *
 * Никакого Minecraft-API — версия-иммунно полностью.
 */
final class JarvisNet2 {
    private JarvisNet2() {
    }

    // ---- веса слоя 1 (обучены, запечены) ----
    private static final float[] W1_0 = {-0.446280f, -0.171225f, 1.154418f, -0.020266f};
    private static final float[] W1_1 = {1.186797f, 0.346959f, -1.027467f, 0.155254f};
    private static final float[] W1_2 = {-0.862895f, 0.501456f, -0.301159f, -0.184034f};
    private static final float[] W1_3 = {-0.017995f, 0.746090f, 0.734965f, -0.451684f};
    private static final float[] W1_4 = {0.658056f, 0.348095f, -0.353603f, 0.088838f};
    private static final float[] W1_5 = {-0.265933f, 2.337313f, -0.187841f, -0.004393f};
    private static final float[] W1_6 = {0.813826f, -1.507280f, 0.451406f, 0.090442f};
    private static final float[] W1_7 = {-1.597094f, -0.480213f, -0.971341f, -0.311548f};

    private static final float B1_0 = -0.278827f;
    private static final float B1_1 = -0.331810f;
    private static final float B1_2 = -0.186130f;
    private static final float B1_3 = 0.327748f;
    private static final float B1_4 = 0.075720f;
    private static final float B1_5 = -0.396650f;
    private static final float B1_6 = -0.214574f;
    private static final float B1_7 = 3.239049f;

    private static final float[] W2 = {1.432532f, 0.748860f, -0.801448f, 0.020850f,
            0.538248f, 1.573701f, 1.268640f, -1.599061f};
    private static final float B2 = 0.996891f;

    // ---- предвыделенные буферы (ноль аллокаций в forward) ----
    private static final float[] H = new float[8];

    /** Прогноз риска 0..1. Все входы уже нормализованы: hourWave 0..1, total — счёт областей 0..27,
     *  near — счёт «рядом» областей, yellow — 0/1. Вызывается из рендер-потока — дешёвый и чистый. */
    static float risk(float hourWave, float total, float near, float yellow) {
        float x0 = hourWave;
        float x1 = total / 27f;
        float x2 = Math.min(near / 4f, 1f);
        float x3 = yellow;
        H[0] = tanh(W1_0[0] * x0 + W1_0[1] * x1 + W1_0[2] * x2 + W1_0[3] * x3 + B1_0);
        H[1] = tanh(W1_1[0] * x0 + W1_1[1] * x1 + W1_1[2] * x2 + W1_1[3] * x3 + B1_1);
        H[2] = tanh(W1_2[0] * x0 + W1_2[1] * x1 + W1_2[2] * x2 + W1_2[3] * x3 + B1_2);
        H[3] = tanh(W1_3[0] * x0 + W1_3[1] * x1 + W1_3[2] * x2 + W1_3[3] * x3 + B1_3);
        H[4] = tanh(W1_4[0] * x0 + W1_4[1] * x1 + W1_4[2] * x2 + W1_4[3] * x3 + B1_4);
        H[5] = tanh(W1_5[0] * x0 + W1_5[1] * x1 + W1_5[2] * x2 + W1_5[3] * x3 + B1_5);
        H[6] = tanh(W1_6[0] * x0 + W1_6[1] * x1 + W1_6[2] * x2 + W1_6[3] * x3 + B1_6);
        H[7] = tanh(W1_7[0] * x0 + W1_7[1] * x1 + W1_7[2] * x2 + W1_7[3] * x3 + B1_7);
        float o = W2[0] * H[0] + W2[1] * H[1] + W2[2] * H[2] + W2[3] * H[3]
                + W2[4] * H[4] + W2[5] * H[5] + W2[6] * H[6] + W2[7] * H[7] + B2;
        return (float) (1.0 / (1.0 + Math.exp(-o)));
    }

    private static float tanh(float v) {
        return (float) Math.tanh(v);
    }
}
