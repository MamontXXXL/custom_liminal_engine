package com.liminal.engine;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Достраивает недостающие файлы предметов в assets пака, чтобы не писать их руками:
 * items/<имя>.json (описание предмета) и models/item/<имя>.json (модель из текстуры textures/item/<имя>.png
 * или, для блоков, из модели блока). Существующие файлы не трогает.
 */
public final class AssetFixer {
    private AssetFixer() {
    }

    public static void ensureItem(Path assetsNs, String namespace, String name, boolean isBlock) {
        try {
            Path definition = assetsNs.resolve("items").resolve(name + ".json");
            if (Files.exists(definition)) {
                return;
            }
            Path model = assetsNs.resolve("models").resolve("item").resolve(name + ".json");
            if (!Files.exists(model)) {
                String json;
                if (Files.exists(assetsNs.resolve("textures").resolve("item").resolve(name + ".png"))) {
                    json = "{\n  \"parent\": \"minecraft:item/generated\",\n  \"textures\": {\n    \"layer0\": \""
                        + namespace + ":item/" + name + "\"\n  }\n}\n";
                } else if (isBlock && Files.exists(assetsNs.resolve("models").resolve("block").resolve(name + ".json"))) {
                    json = "{\n  \"parent\": \"" + namespace + ":block/" + name + "\"\n}\n";
                } else {
                    CustomLiminalEngine.LOGGER.warn("Предмет {}:{}: нет ни модели, ни текстуры (textures/item/{}.png), он будет без картинки",
                        namespace, name, name);
                    return;
                }
                Files.createDirectories(model.getParent());
                Files.writeString(model, json);
            }
            Files.createDirectories(definition.getParent());
            Files.writeString(definition, "{\n  \"model\": {\n    \"type\": \"minecraft:model\",\n    \"model\": \""
                + namespace + ":item/" + name + "\"\n  }\n}\n");
        } catch (IOException e) {
            CustomLiminalEngine.LOGGER.warn("Не удалось создать файлы предмета {}:{}: {}", namespace, name, e.getMessage());
        }
    }
}
