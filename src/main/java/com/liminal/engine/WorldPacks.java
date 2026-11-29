package com.liminal.engine;

import com.google.gson.Gson;
import com.liminal.engine.core.Packs;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Набор паков мира. Какие паки включены, запоминается в <мир>/liminal/world_packs.json при первом запуске мира.
 * Если при следующих запусках набор отличается, а пак влияет на уровни, игрок получает предупреждение при входе.
 */
public final class WorldPacks {
    private static final Gson GSON = new Gson();
    private static final String PREFIX = "liminal_";
    private static final List<String> WARNINGS = new ArrayList<>();

    private WorldPacks() {
    }

    public static void register() {
        ServerLifecycleEvents.SERVER_STARTED.register(WorldPacks::onStarted);
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            for (String text : WARNINGS) {
                handler.getPlayer().sendSystemMessage(Component.literal(text));
            }
        });
    }

    private static void onStarted(MinecraftServer server) {
        WARNINGS.clear();
        try {
            Path file = server.getWorldPath(LevelResource.ROOT).resolve("liminal").resolve("world_packs.json");
            Path root = FabricLoader.getInstance().getGameDir().resolve("liminal");

            List<String> now = new ArrayList<>();
            for (String id : server.getPackRepository().getSelectedIds()) {
                if (id.startsWith(PREFIX)) {
                    now.add(id.substring(PREFIX.length()));
                }
            }
            now.sort(String::compareTo);

            List<String> saved = read(file);
            if (saved != null) {
                for (String name : now) {
                    if (!saved.contains(name)) {
                        report(root, name, "Пак «" + name + "» включён в мире, который создавался без него. Уровни и генерация могут работать неверно.");
                    }
                }
                for (String name : saved) {
                    if (!now.contains(name)) {
                        report(root, name, "Пак «" + name + "» был в этом мире, но сейчас не подключён. Его блоки и уровни могут пропасть или сломаться.");
                    }
                }
            }
            write(file, now);
        } catch (IOException | RuntimeException e) {
            CustomLiminalEngine.LOGGER.warn("Не удалось проверить набор паков мира: {}", e.getMessage());
        }
    }

    /** Предупреждаем только о паках, которые меняют уровни (или пропали с диска). Остальные изменения тихие. */
    private static void report(Path root, String name, String text) {
        Path dir = Packs.packDir(root, name);
        boolean risky = !Files.isDirectory(dir)
            || Files.isDirectory(dir.resolve("content").resolve("levels"))
            || Files.isDirectory(dir.resolve("content").resolve("modules"));
        CustomLiminalEngine.LOGGER.info("Набор паков мира изменился: {} (предупреждение игроку: {})", name, risky);
        if (risky) {
            WARNINGS.add("[Liminal] " + text);
        }
    }

    private static List<String> read(Path file) throws IOException {
        if (!Files.exists(file)) {
            return null;
        }
        String[] data = GSON.fromJson(Files.readString(file), String[].class);
        return data == null ? new ArrayList<>() : new ArrayList<>(Arrays.asList(data));
    }

    private static void write(Path file, List<String> packs) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, GSON.toJson(packs));
    }
}
