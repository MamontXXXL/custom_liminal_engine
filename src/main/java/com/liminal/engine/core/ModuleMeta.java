package com.liminal.engine.core;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Настройки модуля: стыки (коннекторы), можно ли вращать, вес.
 * Хранится рядом с .nbt в файле <имя>.json. Не зависит от Minecraft.
 * Старые поля (например, sockets) при чтении просто игнорируются.
 */
public class ModuleMeta {
    public static final int MAX_CONNECTORS = 10;

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    public int sizeX;
    public int sizeY;
    public int sizeZ;
    public List<Connector> connectors = new ArrayList<>();
    public boolean allowRotation = true;
    public int weight = 10;

    public static ModuleMeta load(Path file) throws IOException {
        if (!Files.exists(file)) {
            return new ModuleMeta();
        }
        ModuleMeta meta;
        try {
            meta = GSON.fromJson(Files.readString(file), ModuleMeta.class);
        } catch (JsonParseException e) {
            throw new IOException("Файл настроек повреждён: " + file.getFileName(), e);
        }
        if (meta == null) {
            meta = new ModuleMeta();
        }
        if (meta.connectors == null) {
            meta.connectors = new ArrayList<>();
        }
        meta.connectors.removeIf(c -> c == null);
        for (Connector c : meta.connectors) {
            if (c.id == null || c.id.isBlank()) {
                c.id = c.shape();
            }
        }
        if (meta.weight < 1) {
            meta.weight = 1;
        }
        return meta;
    }

    public void save(Path file) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, GSON.toJson(this));
    }
}