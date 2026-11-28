package com.liminal.engine;

import com.liminal.engine.core.PackManifest;
import com.liminal.engine.core.Packs;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.network.chat.Component;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackSelectionConfig;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.repository.PackSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

/** Отдаёт Майнкрафту папки liminal/packs/<пак>/ как всегда включённые паки. */
public final class LiminalPackSource {
    private LiminalPackSource() {
    }

    public static void load(PackType type, Consumer<Pack> consumer) {
        Path root = FabricLoader.getInstance().getGameDir().resolve("liminal");
        List<String> names;
        try {
            names = Packs.list(root);
        } catch (IOException e) {
            CustomLiminalEngine.LOGGER.error("Не удалось прочитать папку паков", e);
            return;
        }
        for (String name : names) {
            Path dir = Packs.packDir(root, name);
            Path manifestFile = dir.resolve("pack.json");
            if (!Files.exists(manifestFile) || !Files.isDirectory(dir.resolve(type.getDirectory()))) {
                continue;
            }
            try {
                PackManifest manifest = PackManifest.load(manifestFile);
                String title = manifest.name.isBlank() ? name : manifest.name;
                PackLocationInfo info = new PackLocationInfo(
                    "liminal_" + name, Component.literal(title), PackSource.BUILT_IN, Optional.empty());
                Pack.ResourcesSupplier supplier = new Pack.ResourcesSupplier() {
                    @Override
                    public PackResources openPrimary(PackLocationInfo location) {
                        return new LiminalPackResources(location, dir, type, title);
                    }

                    @Override
                    public PackResources openFull(PackLocationInfo location, Pack.Metadata metadata) {
                        return openPrimary(location);
                    }
                };
                Pack pack = Pack.readMetaAndCreate(
                    info, supplier, type, new PackSelectionConfig(true, Pack.Position.TOP, false));
                if (pack != null) {
                    consumer.accept(pack);
                    CustomLiminalEngine.LOGGER.info("Пак подключён как ресурсы: {}", name);
                } else {
                    CustomLiminalEngine.LOGGER.warn("Пак {}: Майнкрафт не принял метаданные", name);
                }
            } catch (IOException | RuntimeException e) {
                CustomLiminalEngine.LOGGER.error("Пак " + name + " пропущен: " + e.getMessage(), e);
            }
        }
    }
}
