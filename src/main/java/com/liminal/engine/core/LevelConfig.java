package com.liminal.engine.core;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Настройки уровня: packs/<имя>/level.json. Не зависит от Minecraft. */
public class LevelConfig {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    /** Чем заполняются пустоты между модулями. */
    public String filler = "minecraft:stone";
    /** Стартовый модуль измерения; пусто = случайный из тех, у кого есть стык. */
    public String start = "";
    /** На какой высоте стоит низ стартового модуля в измерении (от -64 до 300). */
    public int baseY = 0;

    public static LevelConfig load(Path file) throws IOException {
        if (!Files.exists(file)) {
            return new LevelConfig();
        }
        try {
            LevelConfig config = GSON.fromJson(Files.readString(file), LevelConfig.class);
            if (config == null) {
                config = new LevelConfig();
            }
            if (config.filler == null || config.filler.isBlank()) {
                config.filler = "minecraft:stone";
            }
            if (config.start == null) {
                config.start = "";
            }
            return config;
        } catch (JsonParseException e) {
            throw new IOException("level.json повреждён: " + e.getMessage(), e);
        }
    }

    public void save(Path file) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, GSON.toJson(this));
    }
}