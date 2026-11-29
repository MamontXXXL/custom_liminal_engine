package com.liminal.engine.core;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Сканер контента пака: pack.json, content/blocks, content/items и assets/<namespace>.
 * Только читает файлы и ищет проблемы. Ничего не регистрирует. Не зависит от Minecraft.
 */
public final class ContentScanner {

    /** Типы блоков, которые мод уже умеет (остальные пока считаются как simple). */
    public static final Set<String> KNOWN_BLOCK_TYPES = Set.of("simple", "directional", "stairs", "portal");

    public static final class Result {
        public final String pack;
        public String namespace = "";
        public String displayName = "";
        /** Есть ли в папке хоть что-то от контента (pack.json, assets или content). */
        public boolean hasContent;
        public int blocks;
        public int items;
        public int models;
        public int textures;
        public final List<String> errors = new ArrayList<>();
        public final List<String> warnings = new ArrayList<>();

        Result(String pack) {
            this.pack = pack;
        }

        void error(String text) {
            if (!errors.contains(text)) {
                errors.add(text);
            }
        }

        void warn(String text) {
            if (!warnings.contains(text)) {
                warnings.add(text);
            }
        }
    }

    private ContentScanner() {
    }

    public static Result scan(Path packDir) {
        Result r = new Result(packDir.getFileName().toString());
        Path manifest = packDir.resolve("pack.json");
        Path contentDir = packDir.resolve("content");
        Path assetsDir = packDir.resolve("assets");

        r.hasContent = Files.exists(manifest) || Files.isDirectory(contentDir) || Files.isDirectory(assetsDir);
        if (!r.hasContent) {
            return r;
        }
        if (!Files.exists(manifest)) {
            r.error("нет pack.json (без него контент пака не загрузится)");
            return r;
        }

        JsonObject m = readObject(manifest, r, "pack.json");
        if (m == null) {
            return r;
        }
        r.namespace = str(m, "namespace", "");
        r.displayName = str(m, "name", r.pack);
        if (!r.namespace.matches("[a-z0-9_.-]+")) {
            r.error("pack.json: namespace нужен из строчных латинских букв, цифр и _ . -");
            return r;
        }

        Path ns = assetsDir.resolve(r.namespace);
        if (!Files.isDirectory(ns)) {
            r.warn("нет папки assets/" + r.namespace + "/ (модели и текстуры не найдены)");
        }
        r.models = count(ns.resolve("models"), ".json");
        r.textures = count(ns.resolve("textures"), ".png");

        scanBlocks(contentDir.resolve("blocks"), ns, r);
        scanItems(contentDir.resolve("items"), ns, r);
        scanSounds(ns.resolve("sounds"), r);
        return r;
    }

    // ---------- Блоки ----------

    private static void scanBlocks(Path dir, Path ns, Result r) {
        for (Path file : listJson(dir)) {
            String fileName = file.getFileName().toString();
            String name = fileName.substring(0, fileName.length() - 5);
            if (!name.matches("[a-z0-9_]+")) {
                r.error("блок '" + name + "': имя файла только из a-z, 0-9 и _");
                continue;
            }
            JsonObject block = readObject(file, r, "blocks/" + fileName);
            if (block == null) {
                continue;
            }
            r.blocks++;

            String type = str(block, "type", "simple");
            if (!KNOWN_BLOCK_TYPES.contains(type)) {
                r.warn("блок " + name + ": тип '" + type + "' пока не поддерживается");
            }

            Path stateFile = ns.resolve("blockstates").resolve(name + ".json");
            if (!Files.exists(stateFile)) {
                r.error("блок " + name + ": нет blockstates/" + name + ".json");
                continue;
            }
            JsonObject state = readObject(stateFile, r, "blockstates/" + name + ".json");
            if (state == null) {
                continue;
            }
            Set<String> seen = new HashSet<>();
            for (String model : blockstateModels(state)) {
                checkModel(model, ns, r, "блок " + name, seen);
            }
        }
    }

    private static List<String> blockstateModels(JsonObject state) {
        List<String> out = new ArrayList<>();
        JsonElement variants = state.get("variants");
        if (variants != null && variants.isJsonObject()) {
            for (Map.Entry<String, JsonElement> e : variants.getAsJsonObject().entrySet()) {
                collectModels(e.getValue(), out);
            }
        }
        JsonElement multipart = state.get("multipart");
        if (multipart != null && multipart.isJsonArray()) {
            for (JsonElement part : multipart.getAsJsonArray()) {
                if (part.isJsonObject()) {
                    collectModels(part.getAsJsonObject().get("apply"), out);
                }
            }
        }
        return out;
    }

    private static void collectModels(JsonElement el, List<String> out) {
        if (el == null) {
            return;
        }
        if (el.isJsonObject()) {
            JsonElement model = el.getAsJsonObject().get("model");
            if (model != null && model.isJsonPrimitive()) {
                out.add(model.getAsString());
            }
        } else if (el.isJsonArray()) {
            for (JsonElement x : el.getAsJsonArray()) {
                collectModels(x, out);
            }
        }
    }

    /** Проверяет модель, её parent и текстуры. Ссылки на minecraft: пропускаются. */
    private static void checkModel(String ref, Path ns, Result r, String who, Set<String> seen) {
        String[] id = splitId(ref);
        if (id[0].equals("minecraft")) {
            return;
        }
        if (!id[0].equals(r.namespace)) {
            r.warn(who + ": ссылка на чужой namespace '" + ref + "' (старый namespace не заменён?)");
            return;
        }
        if (id[1].contains("..")) {
            r.error(who + ": недопустимый путь '" + ref + "'");
            return;
        }
        if (!seen.add(id[1])) {
            return;
        }
        Path file = ns.resolve("models").resolve(id[1] + ".json");
        if (!Files.exists(file)) {
            r.error(who + ": нет модели " + ref);
            return;
        }
        JsonObject model = readObject(file, r, "models/" + id[1] + ".json");
        if (model == null) {
            return;
        }
        JsonElement parent = model.get("parent");
        if (parent != null && parent.isJsonPrimitive()) {
            checkModel(parent.getAsString(), ns, r, who, seen);
        }
        JsonElement textures = model.get("textures");
        if (textures != null && textures.isJsonObject()) {
            for (Map.Entry<String, JsonElement> e : textures.getAsJsonObject().entrySet()) {
                if (e.getValue().isJsonPrimitive()) {
                    checkTexture(e.getValue().getAsString(), ns, r, who);
                }
            }
        }
    }

    private static void checkTexture(String ref, Path ns, Result r, String who) {
        if (ref.startsWith("#")) {
            return;
        }
        String[] id = splitId(ref);
        if (id[0].equals("minecraft")) {
            return;
        }
        if (!id[0].equals(r.namespace)) {
            r.warn(who + ": текстура из чужого namespace '" + ref + "'");
            return;
        }
        if (id[1].contains("..") || !Files.exists(ns.resolve("textures").resolve(id[1] + ".png"))) {
            r.error(who + ": нет текстуры " + ref);
        }
    }

    // ---------- Предметы ----------

    private static void scanItems(Path dir, Path ns, Result r) {
        for (Path file : listJson(dir)) {
            String fileName = file.getFileName().toString();
            String name = fileName.substring(0, fileName.length() - 5);
            if (!name.matches("[a-z0-9_]+")) {
                r.error("предмет '" + name + "': имя файла только из a-z, 0-9 и _");
                continue;
            }
            if (readObject(file, r, "items/" + fileName) == null) {
                continue;
            }
            r.items++;
            if (!Files.exists(ns.resolve("items").resolve(name + ".json"))
                && !Files.exists(ns.resolve("models").resolve("item").resolve(name + ".json"))) {
                r.warn("предмет " + name + ": нет ни items/" + name + ".json, ни models/item/" + name + ".json");
            }
        }
    }

    // ---------- Звуки ----------

    private static void scanSounds(Path dir, Result r) {
        if (!Files.isDirectory(dir)) {
            return;
        }
        try (Stream<Path> files = Files.walk(dir)) {
            files.filter(Files::isRegularFile)
                .filter(p -> !p.getFileName().toString().toLowerCase().endsWith(".ogg"))
                .forEach(p -> r.warn("звук " + p.getFileName() + ": Майнкрафт читает только .ogg"));
        } catch (IOException e) {
            r.warn("не удалось прочитать папку sounds: " + e.getMessage());
        }
    }

    // ---------- Вспомогательное ----------

    private static String[] splitId(String id) {
        int i = id.indexOf(':');
        return i < 0 ? new String[] {"minecraft", id} : new String[] {id.substring(0, i), id.substring(i + 1)};
    }

    private static String str(JsonObject o, String key, String def) {
        JsonElement e = o.get(key);
        return e != null && e.isJsonPrimitive() ? e.getAsString() : def;
    }

    private static JsonObject readObject(Path file, Result r, String label) {
        try {
            JsonElement el = JsonParser.parseString(Files.readString(file));
            if (!el.isJsonObject()) {
                r.error(label + ": ожидался JSON-объект { }");
                return null;
            }
            return el.getAsJsonObject();
        } catch (IOException | RuntimeException e) {
            r.error(label + ": не читается (" + e.getMessage() + ")");
            return null;
        }
    }

    private static List<Path> listJson(Path dir) {
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(dir)) {
            return files.filter(Files::isRegularFile)
                .filter(p -> p.getFileName().toString().endsWith(".json"))
                .sorted()
                .toList();
        } catch (IOException e) {
            return List.of();
        }
    }

    private static int count(Path dir, String ext) {
        if (!Files.isDirectory(dir)) {
            return 0;
        }
        try (Stream<Path> files = Files.walk(dir)) {
            return (int) files.filter(Files::isRegularFile)
                .filter(p -> p.getFileName().toString().endsWith(ext))
                .count();
        } catch (IOException e) {
            return 0;
        }
    }
}
