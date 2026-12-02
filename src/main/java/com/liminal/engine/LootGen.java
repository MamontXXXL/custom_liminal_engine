package com.liminal.engine;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * Генерирует в data пака лут-таблицы блоков (из поля "drops") и теги инструментов (из "tool" и "tier").
 * Файлы с пометкой _liminal_generated мод перезаписывает при каждом запуске, поэтому правки идут через JSON блока.
 * Файл без пометки считается ручным и не трогается.
 */
public final class LootGen {
    private static final String MARK = "_liminal_generated";
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private LootGen() {
    }

    private static boolean mayWrite(Path file) throws IOException {
        return !Files.exists(file) || Files.readString(file).contains(MARK);
    }

    private static JsonObject condition(String name) {
        JsonObject c = new JsonObject();
        c.addProperty("condition", name);
        return c;
    }

    private static JsonObject pool(String item, int min, int max, double chance) {
        JsonObject entry = new JsonObject();
        entry.addProperty("type", "minecraft:item");
        entry.addProperty("name", item);
        if (min != 1 || max != 1) {
            JsonObject count = new JsonObject();
            count.addProperty("type", "minecraft:uniform");
            count.addProperty("min", min);
            count.addProperty("max", max);
            JsonObject fn = new JsonObject();
            fn.addProperty("function", "minecraft:set_count");
            fn.add("count", count);
            JsonArray fns = new JsonArray();
            fns.add(fn);
            entry.add("functions", fns);
        }
        JsonArray conditions = new JsonArray();
        conditions.add(condition("minecraft:survives_explosion"));
        if (chance < 1.0) {
            JsonObject random = condition("minecraft:random_chance");
            random.addProperty("chance", chance);
            conditions.add(random);
        }
        JsonArray entries = new JsonArray();
        entries.add(entry);
        JsonObject pool = new JsonObject();
        pool.addProperty("rolls", 1);
        pool.add("conditions", conditions);
        pool.add("entries", entries);
        return pool;
    }

    /**
     * drops: нет или "self" = блок выпадает сам; "none" = ничего; "ns:item" = этот предмет;
     * массив [{"item": "ns:item", "min": 1, "max": 3, "chance": 0.5}] = несколько.
     */
    public static void writeLoot(Path packDir, String namespace, String name, JsonElement drops) {
        Path file = packDir.resolve("data").resolve(namespace).resolve("loot_table").resolve("blocks").resolve(name + ".json");
        try {
            if (!mayWrite(file)) {
                return;
            }
            String self = namespace + ":" + name;
            JsonArray pools = new JsonArray();
            if (drops == null || drops.isJsonNull() || (drops.isJsonPrimitive() && drops.getAsString().equals("self"))) {
                pools.add(pool(self, 1, 1, 1.0));
            } else if (drops.isJsonPrimitive() && drops.getAsString().equals("none")) {
                // пустой список: ничего не выпадает
            } else if (drops.isJsonPrimitive()) {
                pools.add(pool(drops.getAsString(), 1, 1, 1.0));
            } else if (drops.isJsonArray()) {
                for (JsonElement e : drops.getAsJsonArray()) {
                    if (!e.isJsonObject()) {
                        continue;
                    }
                    JsonObject d = e.getAsJsonObject();
                    String item = d.has("item") ? d.get("item").getAsString() : self;
                    int min = d.has("min") ? d.get("min").getAsInt() : 1;
                    int max = d.has("max") ? d.get("max").getAsInt() : min;
                    double chance = d.has("chance") ? d.get("chance").getAsDouble() : 1.0;
                    pools.add(pool(item, Math.max(0, min), Math.max(min, max), chance));
                }
            }
            JsonObject root = new JsonObject();
            root.addProperty("type", "minecraft:block");
            root.add("pools", pools);
            root.addProperty("random_sequence", namespace + ":blocks/" + name);
            root.addProperty(MARK, true);
            Files.createDirectories(file.getParent());
            Files.writeString(file, GSON.toJson(root));
        } catch (IOException | RuntimeException e) {
            CustomLiminalEngine.LOGGER.warn("Не удалось создать лут-таблицу {}:{}: {}", namespace, name, e.getMessage());
        }
    }

    /** tags: путь тега внутри minecraft (например "mineable/pickaxe") -> id блоков. */
    public static void writeTags(Path packDir, Map<String, List<String>> tags) {
        for (Map.Entry<String, List<String>> e : tags.entrySet()) {
            Path file = packDir.resolve("data").resolve("minecraft").resolve("tags").resolve("block").resolve(e.getKey() + ".json");
            try {
                if (!mayWrite(file)) {
                    continue;
                }
                JsonObject root = new JsonObject();
                root.addProperty("replace", false);
                JsonArray values = new JsonArray();
                e.getValue().forEach(values::add);
                root.add("values", values);
                root.addProperty(MARK, true);
                Files.createDirectories(file.getParent());
                Files.writeString(file, GSON.toJson(root));
            } catch (IOException | RuntimeException ex) {
                CustomLiminalEngine.LOGGER.warn("Не удалось создать тег {}: {}", e.getKey(), ex.getMessage());
            }
        }
    }
}
