package com.liminal.engine;

import com.liminal.engine.core.PackManifest;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Уровни, которые приносят паки. Если в pack.json есть "level": "level_0", для пака создаётся измерение
 * <namespace>:level_0 (файл в data пака, он попадает в мир вместе с датапаком), а генерирует его сам пак:
 * его modules, level.json и rules.json.
 */
public final class PackLevels {
    /** pack: имя папки пака; dimension: id измерения; slot: ключ для LevelManager ("pack:<имя>"). */
    public record Entry(String pack, String dimension, String slot, PackManifest.Music music) {
    }

    private static final Map<String, Entry> BY_PACK = new LinkedHashMap<>();

    private PackLevels() {
    }

    static void register(Path packDir, String packName, PackManifest manifest) {
        String level = manifest.level;
        if (level == null || level.isBlank()) {
            return;
        }
        if (!level.matches("[a-z0-9_]+")) {
            CustomLiminalEngine.LOGGER.warn("Пак {}: некорректное имя уровня '{}' (нужны a-z, 0-9, _)", packName, level);
            return;
        }
        String slot = "pack:" + packName;
        String json = "{\n"
            + "  \"type\": \"minecraft:overworld\",\n"
            + "  \"generator\": {\n"
            + "    \"type\": \"custom_liminal_engine:level\",\n"
            + "    \"slot\": \"" + slot + "\",\n"
            + "    \"settings\": {\n"
            + "      \"biome\": \"minecraft:the_void\",\n"
            + "      \"features\": false,\n"
            + "      \"lakes\": false,\n"
            + "      \"layers\": []\n"
            + "    }\n"
            + "  }\n"
            + "}\n";
        Path file = packDir.resolve("data").resolve(manifest.namespace).resolve("dimension").resolve(level + ".json");
        try {
            Files.createDirectories(file.getParent());
            if (!Files.exists(file) || !Files.readString(file).equals(json)) {
                Files.writeString(file, json);
            }
            BY_PACK.put(packName, new Entry(packName, manifest.namespace + ":" + level, slot, manifest.music));
            CustomLiminalEngine.LOGGER.info("Пак {} приносит уровень {}:{}", packName, manifest.namespace, level);
        } catch (IOException e) {
            CustomLiminalEngine.LOGGER.error("Не удалось создать измерение пака " + packName, e);
        }
    }

    public static Entry byPack(String packName) {
        return BY_PACK.get(packName);
    }

    public static java.util.Collection<Entry> all() {
        return BY_PACK.values();
    }

    public static List<String> packNames() {
        return new ArrayList<>(BY_PACK.keySet());
    }
}
