package com.liminal.engine.core;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;

/** Общие настройки мода: liminal/settings.json. Не зависит от Minecraft. */
public class Settings {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    /** Пак, с которым сейчас работают команды. */
    public String activePack = "default";
    /** Какой пак генерирует каждое измерение: level_1 -> имя пака. */
    public Map<String, String> dimensions = new TreeMap<>();

    public static Settings load(Path file) throws IOException {
        if (!Files.exists(file)) {
            return new Settings();
        }
        try {
            Settings settings = GSON.fromJson(Files.readString(file), Settings.class);
            if (settings == null) {
                settings = new Settings();
            }
            if (settings.activePack == null || settings.activePack.isBlank()) {
                settings.activePack = "default";
            }
            if (settings.dimensions == null) {
                settings.dimensions = new TreeMap<>();
            }
            return settings;
        } catch (JsonParseException e) {
            throw new IOException("settings.json повреждён: " + e.getMessage(), e);
        }
    }

    public void save(Path file) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, GSON.toJson(this));
    }
}