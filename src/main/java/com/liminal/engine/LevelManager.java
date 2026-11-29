package com.liminal.engine;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import com.liminal.engine.core.GrowthGenerator;
import com.liminal.engine.core.LevelConfig;
import com.liminal.engine.core.ModuleMeta;
import com.liminal.engine.core.Packs;
import com.liminal.engine.core.Settings;
import com.liminal.engine.core.SocketRules;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.stream.Stream;

/**
 * Состояние одного измерения-слота: какой пак его строит, растущая структура, кэш модулей.
 * Чанки генерируются в рабочих потоках, поэтому всё здесь потокобезопасно.
 */
public final class LevelManager {
    // Высота обычного мира (тип измерения minecraft:overworld)
    public static final int MIN_Y = -64;
    public static final int MAX_Y = 319;

    private static final Gson GSON = new GsonBuilder().create();
    private static final Map<String, LevelManager> ACTIVE = new HashMap<>();
    private static MinecraftServer server;

    private static class Layout {
        String pack;
        GrowthGenerator.SavedState state;
    }

    // ---------- Жизненный цикл ----------

    public static synchronized void onServerStart(MinecraftServer s) {
        server = s;
        ACTIVE.clear();
    }

    public static synchronized void onServerStop() {
        saveAll();
        ACTIVE.clear();
        server = null;
    }

    public static synchronized void saveAll() {
        for (LevelManager manager : ACTIVE.values()) {
            manager.save();
        }
    }

    /** Забыть слот (после смены пака): при следующем чанке он загрузится заново. */
    public static synchronized void reset(String slot) {
        LevelManager manager = ACTIVE.remove(slot);
        if (manager != null) {
            manager.save();
        }
    }

    public static synchronized LevelManager forSlot(String slot) throws IOException {
        if (server == null) {
            throw new IOException("сервер ещё не запущен");
        }
        LevelManager manager = ACTIVE.get(slot);
        if (manager == null) {
            manager = new LevelManager(slot);
            ACTIVE.put(slot, manager);
        }
        return manager;
    }

    // ---------- Экземпляр ----------

    private final String pack;
    private final Path modulesDir;
    private final Path layoutFile;
    private final GrowthGenerator growth;
    private final BlockState filler;
    private final int baseY;
    private final int fillHeight;
    private final Map<String, ModuleBlocks> blocksCache = new HashMap<>();
    private volatile boolean dirty;

    private LevelManager(String slot) throws IOException {
        Path root = FabricLoader.getInstance().getGameDir().resolve("liminal");
        Settings settings = Settings.load(root.resolve("settings.json"));
        this.pack = slot.startsWith("pack:") ? slot.substring(5) : settings.dimensions.getOrDefault(slot, settings.activePack);
        Path packDir = Packs.packDir(root, pack);
        this.modulesDir = packDir.resolve("modules");
        LevelConfig config = LevelConfig.load(packDir.resolve("level.json"));
        SocketRules rules = SocketRules.load(packDir.resolve("rules.json"));
        this.baseY = Math.max(MIN_Y, Math.min(MAX_Y, config.baseY));

        Identifier id = Identifier.tryParse(config.filler);
        Block block = id == null ? Blocks.STONE : BuiltInRegistries.BLOCK.getOptional(id).orElse(Blocks.STONE);
        this.filler = block.defaultBlockState();

        // Модули пака
        List<GrowthGenerator.Piece> pieces = new ArrayList<>();
        int maxHeight = 1;
        if (Files.isDirectory(modulesDir)) {
            List<Path> files;
            try (Stream<Path> stream = Files.list(modulesDir)) {
                files = stream.filter(p -> p.toString().endsWith(".nbt")).sorted().toList();
            }
            for (Path file : files) {
                String name = file.getFileName().toString().replaceAll("\\.nbt$", "");
                ModuleMeta meta = ModuleMeta.load(modulesDir.resolve(name + ".json"));
                ModuleBlocks mb = blocks(name);
                pieces.add(new GrowthGenerator.Piece(
                    name, mb.sizeX, mb.sizeY, mb.sizeZ, meta.connectors, meta.allowRotation, meta.weight));
                maxHeight = Math.max(maxHeight, mb.sizeY);
            }
        }
        this.fillHeight = maxHeight;

        // Сохранённая раскладка этого измерения (если пак тот же)
        this.layoutFile = server.getWorldPath(LevelResource.ROOT).resolve("liminal").resolve(slot.replace(':', '_') + ".json");
        GrowthGenerator.SavedState saved = null;
        if (Files.exists(layoutFile)) {
            try {
                Layout layout = GSON.fromJson(Files.readString(layoutFile), Layout.class);
                if (layout != null && pack.equals(layout.pack)) {
                    saved = layout.state;
                }
            } catch (JsonParseException ignored) {
                // повреждённый файл: начнём заново
            }
        }

        long seed = saved != null ? saved.seed() : new Random().nextLong();
        this.growth = GrowthGenerator.session(pieces, rules, seed);
        boolean restored = saved != null && growth.importState(saved);
        if (!restored && !growth.begin(config.start.isBlank() ? null : config.start)) {
            throw new IOException("в паке '" + pack + "' нет модуля со стыками, с которого можно начать");
        }
    }

    private synchronized ModuleBlocks blocks(String name) throws IOException {
        ModuleBlocks mb = blocksCache.get(name);
        if (mb == null) {
            mb = ModuleBlocks.load(modulesDir.resolve(name + ".nbt"));
            blocksCache.put(name, mb);
        }
        return mb;
    }

    /** Где появляется игрок: позиция якоря стартового модуля. */
    public BlockPos spawnPos() throws IOException {
        GrowthGenerator.Placement start = growth.first();
        ModuleBlocks mb = blocks(start.name());
        return new BlockPos(start.x() + mb.anchorX, baseY + start.y() + mb.anchorY, start.z() + mb.anchorZ);
    }

    /** Заполняет новый чанк: сначала заполнитель, поверх него куски модулей. */
    public void fillChunk(ChunkAccess chunk) {
        ChunkPos cp = chunk.getPos();
        int minX = cp.getMinBlockX();
        int minZ = cp.getMinBlockZ();
        List<GrowthGenerator.Placement> placements = growth.chunkPlacements(minX >> 4, minZ >> 4);
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

        int yLo = Math.max(MIN_Y, baseY);
        int yHi = Math.min(MAX_Y + 1, baseY + fillHeight);
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                for (int y = yLo; y < yHi; y++) {
                    chunk.setBlockState(pos.set(minX + x, y, minZ + z), filler, 0);
                }
            }
        }

        for (GrowthGenerator.Placement p : placements) {
            try {
                blocks(p.name()).write(chunk, minX, minZ, p.rotation(), p.x(), baseY + p.y(), p.z(), pos);
            } catch (IOException e) {
                CustomLiminalEngine.LOGGER.error("Не удалось прочитать модуль {}", p.name(), e);
            }
        }
        dirty = true;
    }

    public synchronized void save() {
        if (!dirty) {
            return;
        }
        try {
            Files.createDirectories(layoutFile.getParent());
            Layout layout = new Layout();
            layout.pack = pack;
            layout.state = growth.exportState();
            Files.writeString(layoutFile, GSON.toJson(layout));
            dirty = false;
        } catch (IOException e) {
            CustomLiminalEngine.LOGGER.error("Не удалось сохранить раскладку уровня", e);
        }
    }
}