package com.liminal.engine;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/** Считает форму блока (коллизию и рамку) по элементам его модели из blockstate пака. */
public final class ModelShapes {
    private static final Direction[] SIDES = {Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST};

    private ModelShapes() {
    }

    /** Формы для 4 сторон. Если что-то не читается, возвращает null (блок будет полным кубом). */
    public static Map<Direction, VoxelShape> directional(Path assetsNs, String namespace, String blockName) {
        try {
            Path stateFile = assetsNs.resolve("blockstates").resolve(blockName + ".json");
            JsonObject variants = JsonParser.parseString(Files.readString(stateFile))
                .getAsJsonObject().getAsJsonObject("variants");
            Map<Direction, VoxelShape> result = new EnumMap<>(Direction.class);
            for (Direction side : SIDES) {
                JsonElement variant = variants.get("facing=" + side.getName());
                if (variant != null && variant.isJsonArray()) {
                    variant = variant.getAsJsonArray().get(0);
                }
                if (variant == null || !variant.isJsonObject()) {
                    return null;
                }
                JsonObject v = variant.getAsJsonObject();
                int rotY = v.has("y") ? v.get("y").getAsInt() : 0;
                List<double[]> boxes = elements(assetsNs, namespace, v.get("model").getAsString(), 0);
                if (boxes == null || boxes.isEmpty()) {
                    return null;
                }
                VoxelShape shape = Shapes.empty();
                for (double[] b : boxes) {
                    shape = Shapes.or(shape, rotated(b, rotY));
                }
                result.put(side, shape);
            }
            return result;
        } catch (IOException | RuntimeException e) {
            CustomLiminalEngine.LOGGER.warn("Форма блока {}:{} не прочитана, будет полный куб: {}", namespace, blockName, e.getMessage());
            return null;
        }
    }

    /** Ищет "elements" в модели или её родителях (только внутри пака). Коробки в пикселях 0..16. */
    private static List<double[]> elements(Path assetsNs, String namespace, String ref, int depth) throws IOException {
        if (depth > 8) {
            return null;
        }
        String ns = namespace;
        String path = ref;
        int colon = ref.indexOf(':');
        if (colon >= 0) {
            ns = ref.substring(0, colon);
            path = ref.substring(colon + 1);
        }
        if (!ns.equals(namespace) || path.contains("..")) {
            return null;
        }
        Path file = assetsNs.resolve("models").resolve(path + ".json");
        if (!Files.exists(file)) {
            return null;
        }
        JsonObject model = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
        JsonArray elements = model.has("elements") ? model.getAsJsonArray("elements") : null;
        if (elements != null) {
            List<double[]> boxes = new ArrayList<>();
            for (JsonElement e : elements) {
                JsonArray from = e.getAsJsonObject().getAsJsonArray("from");
                JsonArray to = e.getAsJsonObject().getAsJsonArray("to");
                boxes.add(new double[] {
                    from.get(0).getAsDouble(), from.get(1).getAsDouble(), from.get(2).getAsDouble(),
                    to.get(0).getAsDouble(), to.get(1).getAsDouble(), to.get(2).getAsDouble()});
            }
            return boxes;
        }
        if (model.has("parent")) {
            return elements(assetsNs, namespace, model.get("parent").getAsString(), depth + 1);
        }
        return null;
    }

    /** Поворот коробки вокруг оси Y по часовой стрелке (как "y" в blockstate), с обрезкой по блоку. */
    private static VoxelShape rotated(double[] b, int rotY) {
        double x1 = b[0], z1 = b[2], x2 = b[3], z2 = b[5];
        int turns = ((rotY % 360) + 360) % 360 / 90;
        for (int i = 0; i < turns; i++) {
            // (x, z) -> (16 - z, x)
            double nx1 = 16 - z2, nx2 = 16 - z1, nz1 = x1, nz2 = x2;
            x1 = nx1; x2 = nx2; z1 = nz1; z2 = nz2;
        }
        return Block.box(
            clamp(Math.min(x1, x2)), clamp(Math.min(b[1], b[4])), clamp(Math.min(z1, z2)),
            clamp(Math.max(x1, x2)), clamp(Math.max(b[1], b[4])), clamp(Math.max(z1, z2)));
    }

    private static double clamp(double v) {
        return Math.max(0, Math.min(16, v));
    }
}
