package com.liminal.engine;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.liminal.engine.core.PackManifest;
import com.liminal.engine.core.Packs;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/**
 * Регистрирует блоки из паков: liminal/packs/<пак>/content/blocks/*.json.
 * Типы блоков: simple (полный блок), directional (поворот на 4 стороны, форма из модели), stairs (как ступенька).
 * Предметы собираются по пакам для вкладки LiminalTab. Вызывается один раз при старте игры. Состав паков меняется только перезапуском.
 */
public final class ContentLoader {
    private ContentLoader() {
    }

    public static void register() {
        Path root = FabricLoader.getInstance().getGameDir().resolve("liminal");
        List<String> packs;
        try {
            packs = Packs.list(root);
        } catch (IOException e) {
            CustomLiminalEngine.LOGGER.error("Не удалось прочитать папку паков", e);
            return;
        }
        int total = 0;
        List<LiminalTab.PackItems> tabPacks = new ArrayList<>();
        for (String name : packs) {
            Path dir = Packs.packDir(root, name);
            if (!Files.exists(dir.resolve("pack.json"))) {
                continue;
            }
            try {
                PackManifest manifest = PackManifest.load(dir.resolve("pack.json"));
                if (!manifest.namespace.matches("[a-z0-9_.-]+")) {
                    CustomLiminalEngine.LOGGER.warn("Пак {}: некорректный namespace, пропущен", name);
                    continue;
                }
                PackLevels.register(dir, name, manifest);
                List<Item> packItems = new ArrayList<>();
                total += registerBlocks(dir.resolve("content").resolve("blocks"), dir.resolve("assets").resolve(manifest.namespace), manifest.namespace, packItems);
                if (!packItems.isEmpty()) {
                    tabPacks.add(new LiminalTab.PackItems(manifest.name.isBlank() ? name : manifest.name, packItems));
                }
            } catch (IOException | RuntimeException e) {
                CustomLiminalEngine.LOGGER.error("Пак " + name + " пропущен: " + e.getMessage(), e);
            }
        }
        LiminalTab.register(tabPacks);
        CustomLiminalEngine.LOGGER.info("Контент паков: зарегистрировано блоков {}", total);
    }

    private static int registerBlocks(Path blocksDir, Path assetsNs, String namespace, List<Item> out) throws IOException {
        if (!Files.isDirectory(blocksDir)) {
            return 0;
        }
        List<Path> files;
        try (Stream<Path> s = Files.list(blocksDir)) {
            files = s.filter(p -> p.getFileName().toString().endsWith(".json")).sorted().toList();
        }
        int count = 0;
        for (Path file : files) {
            String fileName = file.getFileName().toString();
            String blockName = fileName.substring(0, fileName.length() - 5);
            try {
                if (!blockName.matches("[a-z0-9_]+")) {
                    CustomLiminalEngine.LOGGER.warn("Блок '{}': недопустимое имя файла, пропущен", blockName);
                    continue;
                }
                JsonObject json = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
                String type = str(json, "type", "simple");
                if (!type.equals("simple") && !type.equals("directional") && !type.equals("stairs") && !type.equals("portal") && !type.equals("trigger")) {
                    CustomLiminalEngine.LOGGER.info("Блок {}:{}: тип '{}' пока не поддерживается, пропущен", namespace, blockName, type);
                    continue;
                }
                if (registerBlock(namespace, blockName, type, json, assetsNs, blocksDir.getParent().getParent(), out)) {
                    count++;
                }
            } catch (RuntimeException e) {
                CustomLiminalEngine.LOGGER.error("Блок " + namespace + ":" + blockName + " пропущен: " + e.getMessage(), e);
            }
        }
        return count;
    }

    private static boolean registerBlock(String namespace, String name, String type, JsonObject json,
                                         Path assetsNs, Path packDir, List<Item> out) {
        Identifier id = Identifier.fromNamespaceAndPath(namespace, name);
        if (BuiltInRegistries.BLOCK.containsKey(id)) {
            CustomLiminalEngine.LOGGER.warn("Блок {} уже зарегистрирован, пропущен", id);
            return false;
        }
        float hardness = num(json, "hardness", 1.0f);
        float resistance = num(json, "resistance", 3.0f);
        int light = Math.max(0, Math.min(15, (int) num(json, "light", 0)));

        ResourceKey<Block> blockKey = ResourceKey.create(Registries.BLOCK, id);
        BlockBehaviour.Properties props = BlockBehaviour.Properties.of()
            .setId(blockKey)
            .strength(hardness, resistance);
        if (light > 0) {
            props = props.lightLevel(state -> light);
        }

        Block block;
        switch (type) {
            case "directional" -> {
                boolean opposite = !str(json, "facing", "opposite").equals("player");
                var shapes = ModelShapes.directional(assetsNs, namespace, name);
                if (shapes == null) {
                    CustomLiminalEngine.LOGGER.warn("Блок {}: форма из модели не получена, будет полный куб", id);
                }
                block = new LiminalDirectionalBlock(props, opposite, shapes == null ? java.util.Map.of() : shapes);
            }
            case "stairs" -> block = new StairBlock(Blocks.STONE.defaultBlockState(), props);
            case "portal" -> block = new LiminalPortalBlock(props, str(json, "target", ""));
            case "trigger" -> block = new LiminalTriggerBlock(props, parseActions(json));
            default -> block = new Block(props);
        }
        block = Registry.register(BuiltInRegistries.BLOCK, blockKey, block);

        ResourceKey<Item> itemKey = ResourceKey.create(Registries.ITEM, id);
        Item item = Registry.register(BuiltInRegistries.ITEM, itemKey,
            new BlockItem(block, new Item.Properties().setId(itemKey).useBlockDescriptionPrefix()));
        out.add(item);
        writeLootTable(packDir, namespace, name);
        return true;
    }

    /** Создаёт лут-таблицу «блок выпадает сам» в data пака, если её там ещё нет (свою можно положить вручную). */
    private static void writeLootTable(Path packDir, String namespace, String name) {
        Path file = packDir.resolve("data").resolve(namespace).resolve("loot_table").resolve("blocks").resolve(name + ".json");
        if (Files.exists(file)) {
            return;
        }
        String json = "{\n  \"type\": \"minecraft:block\",\n  \"pools\": [\n    {\n      \"rolls\": 1,\n"
            + "      \"bonus_rolls\": 0,\n      \"conditions\": [ { \"condition\": \"minecraft:survives_explosion\" } ],\n"
            + "      \"entries\": [ { \"type\": \"minecraft:item\", \"name\": \"" + namespace + ":" + name + "\" } ]\n    }\n  ],\n"
            + "  \"random_sequence\": \"" + namespace + ":blocks/" + name + "\"\n}\n";
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, json);
        } catch (IOException e) {
            CustomLiminalEngine.LOGGER.warn("Не удалось создать лут-таблицу для {}:{}: {}", namespace, name, e.getMessage());
        }
    }

    private static List<LiminalTriggerBlock.Action> parseActions(JsonObject json) {
        List<LiminalTriggerBlock.Action> actions = new ArrayList<>();
        JsonElement arr = json.get("actions");
        if (arr != null && arr.isJsonArray()) {
            for (JsonElement e : arr.getAsJsonArray()) {
                if (e.isJsonObject()) {
                    JsonObject o = e.getAsJsonObject();
                    actions.add(new LiminalTriggerBlock.Action(str(o, "do", ""), str(o, "text", ""), str(o, "sound", "")));
                }
            }
        }
        return actions;
    }

    private static String str(JsonObject o, String key, String def) {
        JsonElement e = o.get(key);
        return e != null && e.isJsonPrimitive() ? e.getAsString() : def;
    }

    private static float num(JsonObject o, String key, float def) {
        JsonElement e = o.get(key);
        return e != null && e.isJsonPrimitive() ? e.getAsFloat() : def;
    }
}
