package com.liminal.engine;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** История действий для /liminal undo: у каждого игрока своя. */
public class UndoManager {

    private static final int MAX_ENTRIES = 15;
    private static final long MAX_COST = 4_000_000L; // суммарно блоков в истории

    @FunctionalInterface
    private interface Action {
        void run() throws IOException;
    }

    private record Entry(String description, long cost, Action action) {}

    private static final Map<UUID, Deque<Entry>> STACKS = new HashMap<>();
    private static MinecraftServer currentServer;

    // История относится к конкретному запущенному миру: при смене мира очищаем
    private static void ensureServer(MinecraftServer server) {
        if (server != currentServer) {
            STACKS.clear();
            currentServer = server;
        }
    }

    // ---------- Снимок файла ----------

    public record Snapshot(Path path, byte[] data, boolean valid) {
        void restore() throws IOException {
            if (!valid) {
                return;
            }
            if (data == null) {
                Files.deleteIfExists(path);
            } else {
                Files.createDirectories(path.getParent());
                Files.write(path, data);
            }
        }
    }

    /** Запоминает содержимое файла (или то, что его не было). */
    public static Snapshot snapshot(Path path) {
        try {
            return new Snapshot(path, Files.exists(path) ? Files.readAllBytes(path) : null, true);
        } catch (IOException e) {
            return new Snapshot(path, null, false);
        }
    }

    public static void pushFiles(CommandSourceStack source, String description, Snapshot... snapshots) {
        push(source, new Entry(description, 1, () -> {
            for (Snapshot snapshot : snapshots) {
                snapshot.restore();
            }
        }));
    }

    // ---------- Снимок блоков ----------

    /** Запоминает, что стоит в области сейчас. Вызывать ДО изменения мира. */
    public static StructureTemplate capture(ServerLevel level, BlockPos origin, Vec3i size) {
        StructureTemplate template = new StructureTemplate();
        template.fillFromWorld(level, origin, size, false, List.of());
        return template;
    }

    public static void pushBlocks(CommandSourceStack source, String description, ServerLevel level,
                                  BlockPos origin, Vec3i size, StructureTemplate backup) {
        long cost = (long) size.getX() * size.getY() * size.getZ();
        ResourceKey<Level> dimension = level.dimension();
        MinecraftServer server = source.getServer();
        push(source, new Entry(description, cost, () -> {
            ServerLevel target = server.getLevel(dimension);
            if (target == null) {
                throw new IOException("мир недоступен");
            }
            backup.placeInWorld(target, origin, origin, new StructurePlaceSettings(),
                target.getRandom(), Block.UPDATE_CLIENTS);
        }));
    }

    // ---------- Стек ----------

    private static void push(CommandSourceStack source, Entry entry) {
        if (!(source.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        ensureServer(source.getServer());
        Deque<Entry> stack = STACKS.computeIfAbsent(player.getUUID(), id -> new ArrayDeque<>());
        stack.addLast(entry);

        long total = 0;
        for (Entry e : stack) {
            total += e.cost();
        }
        while (stack.size() > MAX_ENTRIES || (total > MAX_COST && stack.size() > 1)) {
            total -= stack.removeFirst().cost();
        }
    }

    // ---------- Команда /liminal undo [количество] ----------

    public static int undoOne(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        return undo(ctx.getSource(), 1);
    }

    public static int undoMany(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        return undo(ctx.getSource(), IntegerArgumentType.getInteger(ctx, "count"));
    }

    private static int undo(CommandSourceStack source, int count) throws CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        ensureServer(source.getServer());
        Deque<Entry> stack = STACKS.get(player.getUUID());
        if (stack == null || stack.isEmpty()) {
            source.sendFailure(Component.literal("Отменять нечего"));
            return 0;
        }

        List<String> done = new ArrayList<>();
        while (done.size() < count && !stack.isEmpty()) {
            Entry entry = stack.removeLast();
            try {
                entry.action().run();
            } catch (IOException e) {
                source.sendFailure(Component.literal("Не удалось отменить '" + entry.description() + "': " + e.getMessage()));
                break;
            }
            done.add(entry.description());
        }
        if (!done.isEmpty()) {
            source.sendSuccess(() -> Component.literal("Отменено: " + String.join(", ", done)), false);
        }
        return done.size();
    }
}