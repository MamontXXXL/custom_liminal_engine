package com.liminal.engine.core;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

/** Папки паков уровней: liminal/packs/<имя>/. Не зависит от Minecraft. */
public final class Packs {

    public static Path packsDir(Path root) {
        return root.resolve("packs");
    }

    public static Path packDir(Path root, String pack) {
        return packsDir(root).resolve(pack);
    }

    public static boolean validName(String name) {
        return name.matches("[A-Za-z0-9_.-]+");
    }

    /** Переносит старую раскладку (liminal/modules, rules.json) в пак default. Выполняется один раз. */
    public static void migrate(Path root) throws IOException {
        Path packs = packsDir(root);
        if (Files.exists(packs)) {
            return;
        }
        Path def = packs.resolve("default");
        Files.createDirectories(def);
        Path oldModules = root.resolve("modules");
        if (Files.isDirectory(oldModules)) {
            Files.move(oldModules, def.resolve("modules"));
        }
        Path oldRules = root.resolve("rules.json");
        if (Files.exists(oldRules)) {
            Files.move(oldRules, def.resolve("rules.json"));
        }
        Files.createDirectories(def.resolve("modules"));
        if (!Files.exists(def.resolve("level.json"))) {
            new LevelConfig().save(def.resolve("level.json"));
        }
    }

    public static void create(Path root, String pack) throws IOException {
        Path dir = packDir(root, pack);
        Files.createDirectories(dir.resolve("modules"));
        if (!Files.exists(dir.resolve("level.json"))) {
            new LevelConfig().save(dir.resolve("level.json"));
        }
    }

    public static List<String> list(Path root) throws IOException {
        if (!Files.isDirectory(packsDir(root))) {
            return List.of();
        }
        try (Stream<Path> dirs = Files.list(packsDir(root))) {
            return dirs.filter(Files::isDirectory)
                .map(p -> p.getFileName().toString())
                .sorted()
                .toList();
        }
    }
}