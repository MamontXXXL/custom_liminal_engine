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
    /** Если задано, пак строит свой уровень: имя измерения (a-z, 0-9, _), например "level_0". */
    public String level = "";
    /** Музыка уровня пака (играет игроку, пока он на этом уровне). */
    public Music music = null;

    public static class Music {
        /** id звукового события из sounds.json пака, например "backrooms:theme". */
        public String sound = "";
        /** Длина трека в секундах: через столько он запускается заново. 0 = сыграть один раз. */
        public int length = 0;
        public float volume = 1.0f;
    }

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
            if (manifest.level == null) manifest.level = "";
            return manifest;
        } catch (JsonParseException e) {
            throw new IOException("pack.json повреждён: " + e.getMessage(), e);
        }
    }
}
