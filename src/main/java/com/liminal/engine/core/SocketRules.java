package com.liminal.engine.core;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import com.google.gson.reflect.TypeToken;

import java.io.IOException;
import java.lang.reflect.Type;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;

/**
 * Правила стыковки: какой ID сокета с каким совместим и с каким весом.
 * Хранится в liminal/rules.json. Не зависит от Minecraft.
 *
 * Если для пары явного правила нет, одинаковые ID стыкуются с весом 10,
 * разные не стыкуются. Вес 0 = явный запрет.
 */
public class SocketRules {
    public static final int DEFAULT_SELF_WEIGHT = 10;

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Type TYPE = new TypeToken<TreeMap<String, TreeMap<String, Integer>>>() {}.getType();

    private final Map<String, Map<String, Integer>> links = new TreeMap<>();

    public static SocketRules load(Path file) throws IOException {
        SocketRules rules = new SocketRules();
        if (!Files.exists(file)) {
            return rules;
        }
        try {
            Map<String, Map<String, Integer>> data = GSON.fromJson(Files.readString(file), TYPE);
            if (data != null) {
                rules.links.putAll(data);
            }
        } catch (JsonParseException e) {
            throw new IOException("rules.json повреждён: " + e.getMessage(), e);
        }
        return rules;
    }

    public void save(Path file) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, GSON.toJson(links));
    }

    public void link(String a, String b, int weight) {
        links.computeIfAbsent(a, k -> new TreeMap<>()).put(b, weight);
    }

    public boolean unlink(String a, String b) {
        boolean first = remove(a, b);
        boolean second = remove(b, a);
        return first || second;
    }

    private boolean remove(String a, String b) {
        Map<String, Integer> map = links.get(a);
        if (map == null) {
            return false;
        }
        boolean removed = map.remove(b) != null;
        if (map.isEmpty()) {
            links.remove(a);
        }
        return removed;
    }

    /** Вес стыковки двух ID. 0 = не стыкуются. Порядок a/b не важен. */
    public int weight(String a, String b) {
        Integer explicit = explicit(a, b);
        if (explicit != null) {
            return explicit;
        }
        return a.equals(b) ? DEFAULT_SELF_WEIGHT : 0;
    }

    private Integer explicit(String a, String b) {
        Map<String, Integer> map = links.get(a);
        if (map != null && map.containsKey(b)) {
            return map.get(b);
        }
        map = links.get(b);
        if (map != null && map.containsKey(a)) {
            return map.get(a);
        }
        return null;
    }

    public Map<String, Map<String, Integer>> all() {
        return Collections.unmodifiableMap(links);
    }
}