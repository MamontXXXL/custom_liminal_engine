package com.liminal.engine;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

public class LiminalCommands {

    // Ключи, под которыми якорь хранится в NBT-файле модуля
    private static final String ANCHOR_X = "liminal_anchor_x";
    private static final String ANCHOR_Y = "liminal_anchor_y";
    private static final String ANCHOR_Z = "liminal_anchor_z";

    // Папка, где лежат сохранённые модули
    public static Path modulesDir() {
        return FabricLoader.getInstance().getGameDir().resolve("liminal").resolve("modules");
    }

    // Список имён модулей (имена файлов без .nbt)
    private static List<String> moduleNames() throws IOException {
        if (!Files.exists(modulesDir())) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(modulesDir())) {
            return files
                .map(p -> p.getFileName().toString())
                .filter(n -> n.endsWith(".nbt"))
                .map(n -> n.substring(0, n.length() - 4))
                .sorted()
                .toList();
        }
    }

    // Подсказки в чате при наборе имени модуля
    private static final SuggestionProvider<CommandSourceStack> MODULE_NAMES = (ctx, builder) -> {
        try {
            return SharedSuggestionProvider.suggest(moduleNames(), builder);
        } catch (IOException e) {
            return builder.buildFuture();
        }
    };

    public static void register() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
            dispatcher.register(
                Commands.literal("liminal")
                    .then(Commands.literal("save")
                        .then(Commands.argument("from", BlockPosArgument.blockPos())
                            .then(Commands.argument("to", BlockPosArgument.blockPos())
                                .then(Commands.argument("name", StringArgumentType.word())
                                    .executes(LiminalCommands::save)))))
                    .then(Commands.literal("place")
                        .then(Commands.argument("name", StringArgumentType.word())
                            .suggests(MODULE_NAMES)
                            .executes(LiminalCommands::place)))
                    .then(Commands.literal("list")
                        .executes(LiminalCommands::list))
            )
        );
    }

    private static int save(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        CommandSourceStack source = ctx.getSource();
        ServerLevel level = source.getLevel();

        BlockPos a = BlockPosArgument.getLoadedBlockPos(ctx, "from");
        BlockPos b = BlockPosArgument.getLoadedBlockPos(ctx, "to");
        String name = StringArgumentType.getString(ctx, "name");

        // Из двух углов делаем коробку: левый нижний угол + размер
        BoundingBox box = BoundingBox.fromCorners(a, b);
        BlockPos origin = new BlockPos(box.minX(), box.minY(), box.minZ());
        Vec3i size = new Vec3i(box.getXSpan(), box.getYSpan(), box.getZSpan());

        // Якорь: где стоит игрок относительно левого нижнего угла постройки
        BlockPos feet = BlockPos.containing(source.getPosition());
        int anchorX = feet.getX() - origin.getX();
        int anchorY = feet.getY() - origin.getY();
        int anchorZ = feet.getZ() - origin.getZ();

        // Считываем блоки из мира в шаблон структуры
        StructureTemplate template = new StructureTemplate();
        template.fillFromWorld(level, origin, size, false, List.of());

        // Превращаем шаблон в NBT, докладываем якорь и пишем в файл
        CompoundTag tag = template.save(new CompoundTag());
        tag.putInt(ANCHOR_X, anchorX);
        tag.putInt(ANCHOR_Y, anchorY);
        tag.putInt(ANCHOR_Z, anchorZ);
        try {
            Files.createDirectories(modulesDir());
            Path file = modulesDir().resolve(name + ".nbt");
            NbtIo.writeCompressed(tag, file);
        } catch (IOException e) {
            source.sendFailure(Component.literal("Не удалось сохранить: " + e.getMessage()));
            return 0;
        }

        source.sendSuccess(() -> Component.literal(
            "Модуль '" + name + "' сохранён (" + size.getX() + "x" + size.getY() + "x" + size.getZ()
                + "), якорь: " + anchorX + " " + anchorY + " " + anchorZ), false);
        return 1;
    }

    private static int place(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        ServerLevel level = source.getLevel();
        String name = StringArgumentType.getString(ctx, "name");

        Path file = modulesDir().resolve(name + ".nbt");
        if (!Files.exists(file)) {
            source.sendFailure(Component.literal("Модуль '" + name + "' не найден"));
            return 0;
        }

        // Читаем файл обратно в шаблон структуры и достаём якорь
        StructureTemplate template = new StructureTemplate();
        int anchorX = 0;
        int anchorY = 0;
        int anchorZ = 0;
        try {
            CompoundTag tag = NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap());
            template.load(BuiltInRegistries.BLOCK, tag);
            // Старые модули без якоря получат 0 0 0 и встанут как раньше
            anchorX = tag.getIntOr(ANCHOR_X, 0);
            anchorY = tag.getIntOr(ANCHOR_Y, 0);
            anchorZ = tag.getIntOr(ANCHOR_Z, 0);
        } catch (IOException e) {
            source.sendFailure(Component.literal("Не удалось прочитать: " + e.getMessage()));
            return 0;
        }

        // Левый нижний угол модуля = позиция игрока минус якорь,
        // так игрок оказывается там же относительно постройки, где стоял при сохранении
        BlockPos feet = BlockPos.containing(source.getPosition());
        BlockPos pos = feet.offset(-anchorX, -anchorY, -anchorZ);

        boolean ok = template.placeInWorld(
            level, pos, pos, new StructurePlaceSettings(), level.getRandom(), Block.UPDATE_CLIENTS);

        if (!ok) {
            source.sendFailure(Component.literal("Не удалось поставить модуль '" + name + "'"));
            return 0;
        }

        Vec3i size = template.getSize();
        source.sendSuccess(() -> Component.literal(
            "Модуль '" + name + "' поставлен (" + size.getX() + "x" + size.getY() + "x" + size.getZ() + ")"), false);
        return 1;
    }

    private static int list(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        try {
            List<String> names = moduleNames();
            if (names.isEmpty()) {
                source.sendSuccess(() -> Component.literal("Сохранённых модулей пока нет"), false);
            } else {
                source.sendSuccess(() -> Component.literal("Модули: " + String.join(", ", names)), false);
            }
            return names.size();
        } catch (IOException e) {
            source.sendFailure(Component.literal("Не удалось прочитать папку: " + e.getMessage()));
            return 0;
        }
    }
}