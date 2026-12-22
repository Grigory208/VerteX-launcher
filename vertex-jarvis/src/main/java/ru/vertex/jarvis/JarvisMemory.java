package ru.vertex.jarvis;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;

/**
 * JarvisMemory 0.12.0 — постоянная память Джарвиса (по мотивам OpenJarvis:
 * «AI that remembers your preferences across every session»).
 *
 * Файл <gameDir>/vertex-jarvis-memory.json хранит:
 *  - заметки игрока (/джарвис запомни ...) — до 20, каждая до 100 символов;
 *  - телеметрия (честный учёт, как «efficiency as first-class» у OpenJarvis):
 *    сколько мыслей ИИ, суммарные миллисекунды, сколько раз сработал
 *    процессорный предохранитель, сколько сессий.
 *
 * Память подмешивается в контекст ИИ-запросов, поэтому Джарвис «помнит»
 * игрока между сессиями. Всё — Gson + java.nio, версия-иммунно.
 * Все методы synchronized: пишут и рендер-поток, и daemon-потоки.
 */
final class JarvisMemory {
    private JarvisMemory() {
    }

    static class Data {
        ArrayList<String> notes = new ArrayList<>();
        long aiThoughts = 0;   // сколько раз ИИ ответил
        long aiMs = 0;         // суммарное время генерации, мс
        long guardBlocks = 0;  // сколько раз предохранитель aiCpuMax отправил к правилам
        long sessions = 0;     // сколько сессий видел Джарвис
    }

    private static final Data data = new Data();
    private static Path path = null;
    private static boolean dirty = false;

    /** Вызвать один раз при старте мода (до первого speak). */
    static void load() {
        try {
            path = FabricLoader.getInstance().getGameDir().resolve("vertex-jarvis-memory.json");
            if (Files.exists(path)) {
                Gson g = new Gson();
                Data parsed = g.fromJson(Files.readString(path, StandardCharsets.UTF_8), Data.class);
                if (parsed != null) {
                    if (parsed.notes != null) data.notes = parsed.notes;
                    data.aiThoughts = parsed.aiThoughts;
                    data.aiMs = parsed.aiMs;
                    data.guardBlocks = parsed.guardBlocks;
                    data.sessions = parsed.sessions;
                }
            }
            data.sessions++; // эта сессия
            save();
        } catch (Throwable t) {
            JarvisMod.LOGGER.warn("[vertexjarvis] память не прочитана: {}", t.toString());
        }
    }

    /** Сохраняет, если были изменения (не чаще раза в 30 с — слабый ПК). */
    static synchronized void save() {
        try {
            if (path == null) return;
            long now = System.currentTimeMillis();
            if (!dirty && now - lastSave < 30_000L) return;
            Gson g = new GsonBuilder().setPrettyPrinting().create();
            Files.writeString(path, g.toJson(data), StandardCharsets.UTF_8);
            lastSave = now;
            dirty = false;
        } catch (Throwable t) {
            JarvisMod.LOGGER.warn("[vertexjarvis] память не сохранена: {}", t.toString());
        }
    }

    private static long lastSave = 0;

    /** Заметка игрока: /джарвис запомни <текст>. */
    static synchronized String addNote(String note) {
        String n = note == null ? "" : note.trim();
        if (n.isEmpty()) return null;
        if (n.length() > 100) n = n.substring(0, 100);
        data.notes.remove(n); // без дублей
        data.notes.add(n);
        while (data.notes.size() > 20) data.notes.remove(0); // старые забываются
        dirty = true;
        save();
        return n;
    }

    static synchronized void forgetAll() {
        data.notes.clear();
        dirty = true;
        save();
    }

    /** Последние заметки (для реплики «в памяти»). */
    static synchronized String recentNotes(int max) {
        if (data.notes.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        int from = Math.max(0, data.notes.size() - max);
        for (int i = from; i < data.notes.size(); i++) {
            if (sb.length() > 0) sb.append("; ");
            sb.append(data.notes.get(i));
        }
        return sb.toString();
    }

    /** Заметки для контекста ИИ (пусто — ничего не добавляем). */
    static synchronized String notesForAI() {
        return recentNotes(10);
    }

    static synchronized int noteCount() {
        return data.notes.size();
    }

    /** Телеметрия: ИИ ответил за ms миллисекунд. */
    static synchronized void countThought(long ms) {
        data.aiThoughts++;
        if (ms > 0 && ms < 600_000) data.aiMs += ms;
        dirty = true;
        save();
    }

    /** Телеметрия: предохранитель не пустил ИИ. */
    static synchronized void countGuard() {
        data.guardBlocks++;
        dirty = true;
    }

    /** «Учёт: N мыслей (среднее M мс), предохранитель K раз.» — для доклада. */
    static synchronized String telemetry() {
        if (data.aiThoughts == 0 && data.guardBlocks == 0) return "";
        StringBuilder sb = new StringBuilder(" Учёт: ").append(data.aiThoughts).append(" мыслей ИИ");
        if (data.aiThoughts > 0)
            sb.append(" (среднее ").append(data.aiMs / data.aiThoughts).append(" мс)");
        if (data.guardBlocks > 0) sb.append(", предохранитель ").append(data.guardBlocks).append(" раз");
        return sb.append(".").toString();
    }

    static synchronized long thoughtCount() {
        return data.aiThoughts;
    }

    static synchronized long sessionCount() {
        return data.sessions;
    }
}
