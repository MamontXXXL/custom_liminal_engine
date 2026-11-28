package com.liminal.engine.core;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Манифест пака: packs/<имя>/pack.json. Не зависит от Minecraft. */
public class PackManifest {
    private static final Gson GSON = new Gson();

    public String id = "";
    public String namespace = "";
    public String name = "";
    public String version = "1.0.0";

    public static PackManifest load(Path file) throws IOException {
        try {
            PackManifest manifest = GSON.fromJson(Files.readString(file), PackManifest.class);
            if (manifest == null) {
                throw new IOException("pack.json пустой");
            }
            if (manifest.id == null) manifest.id = "";
            if (manifest.namespace == null) manifest.namespace = "";
            if (manifest.name == null) manifest.name = "";
            if (manifest.version == null) manifest.version = "1.0.0";
            return manifest;
        } catch (JsonParseException e) {
            throw new IOException("pack.json повреждён: " + e.getMessage(), e);
        }
    }
}
