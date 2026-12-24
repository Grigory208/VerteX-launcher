package ru.vertex.jarvis;

/**
 * JarvisNet 0.9.0 — нейросеть с нуля, чистая математика, без библиотек.
 *
 * Архитектура: 6 входов → 8 нейронов (tanh) → 1 выход (sigmoid) = оценка
 * опасности обстановки 0..1 («чуйка Джарвиса»). Веса обучены офлайн
 * (тренер на чистом Python: 6000 синтетических ситуаций, backprop,
 * средняя ошибка 0.012) и запечены константами — на ПК игрока только
 * forward-проход: 6×8+8 умножений, ~микросекунда, ноль аллокаций
 * (массивы предвыделены static final).
 *
 * Это ЧЕСТНАЯ нейросеть, но НЕ языковая модель: она не умеет говорить,
 * только оценивать ситуацию числом. Речь — Ollama/облако (JarvisAI).
 * Полноценный языковой ИИ с нуля на домашнем ПК не обучить (нужны
 * дата-центры и петабайты текста).
 *
 * Входы: hp/20, food/20, ночь(0/1), мобы(≤6)/6, игроки(≤6)/6, бой(0/1).
 * Никаких Minecraft-API — версия-иммунно полностью.
 */
final class JarvisNet {
    private JarvisNet() {
    }

    // ---- веса слоя 1 (обучены, запечены) ----
    private static final float[] W1_0 = {0.3840f, -0.0884f, -0.2081f, -1.3773f, -0.0125f, -1.5444f};
    private static final float[] W1_1 = {-0.5458f, 2.4134f, 0.2276f, 0.5367f, 0.0921f, 0.3373f};
    private static final float[] W1_2 = {0.7639f, -0.0445f, -0.6884f, -0.1148f, -0.6861f, -1.0449f};
    private static final float[] W1_3 = {1.3197f, -0.2006f, 0.4883f, 0.3673f, 0.1619f, 0.8761f};
    private static final float[] W1_4 = {0.3036f, 0.1705f, 1.0953f, -1.4222f, -0.0663f, 0.3902f};
    private static final float[] W1_5 = {0.0306f, 0.0851f, -0.2641f, 1.9056f, 0.1051f, -0.3968f};
    private static final float[] W1_6 = {0.4848f, -0.0656f, 0.7216f, 2.0850f, 0.0325f, 0.5462f};
    private static final float[] W1_7 = {3.2509f, -0.0382f, 0.1560f, 0.1014f, 0.0685f, 0.2819f};
    private static final float[] B1_0 = {-0.1272f};
    private static final float[] B1_1 = {0.2695f};
    private static final float[] B1_2 = {-0.3408f};
    private static final float[] B1_3 = {-1.2758f};
    private static final float[] B1_4 = {-0.3062f};
    private static final float[] B1_5 = {0.1233f};
    private static final float[] B1_6 = {-0.1596f};
    private static final float[] B1_7 = {-1.1683f};
    private static final float[] W2 = {-1.6841f, -1.2992f, -0.4224f, 1.2761f, 0.6704f, 1.2322f, -1.3206f, -1.7691f};
    private static final float[] B2 = {-0.3132f};

    /** Порог «чуйки», после которого Джарвис делится интуицией. */
    static final float INTUITION = 0.70f;

    // предвыделенные рабочие массивы (рендер-поток один — гонки нет)
    private static final float[] HID = new float[8];

    /** Forward-проход: возвращает опасность обстановки 0..1. Без аллокаций. */
    static float danger(float hp, float food, boolean night, int hostiles, int players, boolean combat) {
        float h0 = hp / 20f, f0 = food / 20f, n0 = night ? 1f : 0f;
        float m0 = Math.min(hostiles, 6) / 6f, p0 = Math.min(players, 6) / 6f, c0 = combat ? 1f : 0f;
        float[] w0 = W1_0, w1 = W1_1, w2 = W1_2, w3 = W1_3, w4 = W1_4, w5 = W1_5, w6 = W1_6, w7 = W1_7;
        HID[0] = (float) Math.tanh(w0[0] * h0 + w0[1] * f0 + w0[2] * n0 + w0[3] * m0 + w0[4] * p0 + w0[5] * c0 + B1_0[0]);
        HID[1] = (float) Math.tanh(w1[0] * h0 + w1[1] * f0 + w1[2] * n0 + w1[3] * m0 + w1[4] * p0 + w1[5] * c0 + B1_1[0]);
        HID[2] = (float) Math.tanh(w2[0] * h0 + w2[1] * f0 + w2[2] * n0 + w2[3] * m0 + w2[4] * p0 + w2[5] * c0 + B1_2[0]);
        HID[3] = (float) Math.tanh(w3[0] * h0 + w3[1] * f0 + w3[2] * n0 + w3[3] * m0 + w3[4] * p0 + w3[5] * c0 + B1_3[0]);
        HID[4] = (float) Math.tanh(w4[0] * h0 + w4[1] * f0 + w4[2] * n0 + w4[3] * m0 + w4[4] * p0 + w4[5] * c0 + B1_4[0]);
        HID[5] = (float) Math.tanh(w5[0] * h0 + w5[1] * f0 + w5[2] * n0 + w5[3] * m0 + w5[4] * p0 + w5[5] * c0 + B1_5[0]);
        HID[6] = (float) Math.tanh(w6[0] * h0 + w6[1] * f0 + w6[2] * n0 + w6[3] * m0 + w6[4] * p0 + w6[5] * c0 + B1_6[0]);
        HID[7] = (float) Math.tanh(w7[0] * h0 + w7[1] * f0 + w7[2] * n0 + w7[3] * m0 + w7[4] * p0 + w7[5] * c0 + B1_7[0]);
        float o = W2[0] * HID[0] + W2[1] * HID[1] + W2[2] * HID[2] + W2[3] * HID[3]
                + W2[4] * HID[4] + W2[5] * HID[5] + W2[6] * HID[6] + W2[7] * HID[7] + B2[0];
        return 1f / (1f + (float) Math.exp(-o));
    }
}
