package com.liminal.engine;

import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;
import net.minecraft.SharedConstants;
import net.minecraft.network.chat.Component;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.PathPackResources;
import net.minecraft.server.packs.metadata.pack.PackMetadataSection;
import net.minecraft.server.packs.resources.IoSupplier;
import net.minecraft.util.InclusiveRange;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

/** Папка пака как ресурс-пак. pack.mcmeta генерируется на лету, класть его в папку не нужно. */
public class LiminalPackResources extends PathPackResources {
    private final PackType type;
    private final String description;

    public LiminalPackResources(PackLocationInfo info, Path root, PackType type, String description) {
        super(info, root);
        this.type = type;
        this.description = description;
    }

    @Override
    public IoSupplier<InputStream> getRootResource(String... elements) {
        if (elements.length == 1 && elements[0].equals("pack.mcmeta")) {
            String json = mcmeta();
            return () -> new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8));
        }
        return super.getRootResource(elements);
    }

    private String mcmeta() {
        PackMetadataSection section = new PackMetadataSection(
            Component.literal(description),
            new InclusiveRange<>(SharedConstants.getCurrentVersion().packVersion(type)));
        JsonObject pack = PackMetadataSection.codecForPackType(type)
            .encodeStart(JsonOps.INSTANCE, section)
            .getOrThrow()
            .getAsJsonObject();
        JsonObject root = new JsonObject();
        root.add("pack", pack);
        return root.toString();
    }
}
