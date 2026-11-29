package com.liminal.engine;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import com.liminal.engine.core.LevelConfig;
import com.liminal.engine.core.Packs;
import com.liminal.engine.core.ContentScanner;
import com.liminal.engine.core.GrowthGenerator;
import com.liminal.engine.core.Settings;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.arguments.blocks.BlockInput;
import net.minecraft.commands.arguments.blocks.BlockStateArgument;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import com.liminal.engine.core.Connector;
import com.liminal.engine.core.GridGenerator;
import com.liminal.engine.core.ModuleMeta;
import com.liminal.engine.core.SocketRules;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeSet;
import java.util.stream.Stream;

public class LiminalCommands {

    // Ключи, под которыми якорь хранится в NBT-файле модуля
    private static final String ANCHOR_X = "liminal_anchor_x";
    private static final String ANCHOR_Y = "liminal_anchor_y";
    private static final String ANCHOR_Z = "liminal_anchor_z";

    // Ограничения генерации
    private static final int MAX_GRID = 32;
    private static final int MAX_STEPS = 200_000;

    // Поворот модуля при вставке. Структура вращается вокруг своего угла (0,0),
    // поэтому её нужно сдвинуть обратно в ячейку: на (размер - 1) по нужным осям
    private static final Rotation[] ROTATIONS = {
        Rotation.NONE, Rotation.CLOCKWISE_90, Rotation.CLOCKWISE_180, Rotation.COUNTERCLOCKWISE_90
    };
    private static final int[] SHIFT_X = {0, 1, 1, 0};
    private static final int[] SHIFT_Z = {0, 0, 1, 1};

    private static final String[] FACE_TITLES = {"Север", "Восток", "Юг", "Запад"};

    // ---------- Пути ----------

    private static Path liminalDir() {
        return FabricLoader.getInstance().getGameDir().resolve("liminal");
    }

    public static Path modulesDir() {
        return packDir().resolve("modules");
    }

    private static Path moduleFile(String name) {
        return modulesDir().resolve(name + ".nbt");
    }

    private static Path metaFile(String name) {
        return modulesDir().resolve(name + ".json");
    }

    private static Path rulesFile() {
        return packDir().resolve("rules.json");
    }

    private static Path importDir() {
        return liminalDir().resolve("import");
    }
    
     private static String activePack = "default";

    private static Path packDir() {
        return Packs.packDir(liminalDir(), activePack);
    }

    private static Path levelFile() {
        return packDir().resolve("level.json");
    }

    // ---------- Работа с файлами модулей ----------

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

    private record LoadedModule(StructureTemplate template, CompoundTag tag) {}

    private static LoadedModule readModule(String name) throws IOException {
        CompoundTag tag = NbtIo.readCompressed(moduleFile(name), NbtAccounter.unlimitedHeap());
        StructureTemplate template = new StructureTemplate();
        template.load(BuiltInRegistries.BLOCK, tag);
        return new LoadedModule(template, tag);
    }

    // Настройки модуля; если json ещё нет или размер не записан, достаём размер из самого .nbt
    private static ModuleMeta metaFor(String name) throws IOException {
        ModuleMeta meta = ModuleMeta.load(metaFile(name));
        if (meta.sizeX == 0 || meta.sizeY == 0 || meta.sizeZ == 0) {
            Vec3i size = readModule(name).template().getSize();
            meta.sizeX = size.getX();
            meta.sizeY = size.getY();
            meta.sizeZ = size.getZ();
        }
        return meta;
    }

    /** Стыки модуля для подсветки в мире; null, если прочитать не удалось. */
    public static List<Connector> connectorsOf(String name) {
        try {
            return new ArrayList<>(ModuleMeta.load(metaFile(name)).connectors);
        } catch (IOException e) {
            return null;
        }
    }

    // ---------- Подсказки ----------

    private static final SuggestionProvider<CommandSourceStack> MODULE_NAMES = (ctx, builder) -> {
        try {
            return SharedSuggestionProvider.suggest(moduleNames(), builder);
        } catch (IOException e) {
            return builder.buildFuture();
        }
    };

    private static final SuggestionProvider<CommandSourceStack> IMPORT_FILES = (ctx, builder) -> {
        try {
            List<String> names = new ArrayList<>();
            for (String f : importableFiles()) {
                names.add(f.contains(" ") ? "\"" + f + "\"" : f);
            }
            return SharedSuggestionProvider.suggest(names, builder);
        } catch (IOException e) {
            return builder.buildFuture();
        }
    };

    // ---------- Дерево команд ----------

    public static void register() {
        try {
            Packs.migrate(liminalDir());
            activePack = Settings.load(settingsFile()).activePack;
        } catch (IOException e) {
            CustomLiminalEngine.LOGGER.error("Не удалось подготовить папку паков", e);
        }
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
            dispatcher.register(buildRoot(registryAccess))
        );
    }

    private static RequiredArgumentBuilder<CommandSourceStack, String> moduleArg() {
        return Commands.argument("name", StringArgumentType.word()).suggests(MODULE_NAMES);
    }

    private static RequiredArgumentBuilder<CommandSourceStack, String> wordArg(String name) {
        return Commands.argument(name, StringArgumentType.word());
    }

    private static RequiredArgumentBuilder<CommandSourceStack, Integer> indexArg() {
        return Commands.argument("index", IntegerArgumentType.integer(1, ModuleMeta.MAX_CONNECTORS));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> buildRoot(CommandBuildContext buildContext) {
        return Commands.literal("liminal")
            // /liminal save <имя>  (область берётся из жезла)
            .then(Commands.literal("save")
                .then(wordArg("name").executes(LiminalCommands::save)))
            // /liminal wand  и  /liminal wand connect
            .then(Commands.literal("wand")
                .executes(WandHandler::giveWand)
                .then(Commands.literal("connect").executes(WandHandler::giveConnectorWand)))
            // /liminal import <файл> [имя]
            .then(Commands.literal("import")
                .then(Commands.argument("file", StringArgumentType.string()).suggests(IMPORT_FILES)
                    .executes(LiminalCommands::importDefault)
                    .then(wordArg("name").executes(LiminalCommands::importNamed))))
            // /liminal place <имя>
            .then(Commands.literal("place")
                .then(moduleArg().executes(LiminalCommands::place)))
            // /liminal edit <имя>  (ставит модуль, выделяет область, открывает панель)
            .then(Commands.literal("edit")
                .then(moduleArg().executes(LiminalCommands::edit)))
            // /liminal list
            .then(Commands.literal("list").executes(LiminalCommands::list))
                        // /liminal undo [количество]
            .then(Commands.literal("undo")
                .executes(UndoManager::undoOne)
                .then(Commands.argument("count", IntegerArgumentType.integer(1, 10))
                    .executes(UndoManager::undoMany)))
            // /liminal menu <имя>
            .then(Commands.literal("menu")
                .then(moduleArg().executes(LiminalCommands::menu)))
            // /liminal rotate <имя> <true|false>
            .then(Commands.literal("rotate")
                .then(moduleArg()
                    .then(Commands.argument("allow", BoolArgumentType.bool())
                        .executes(LiminalCommands::rotate))))
            // /liminal weight <имя> <число>
            .then(Commands.literal("weight")
                .then(moduleArg()
                    .then(Commands.argument("value", IntegerArgumentType.integer(1, 1000))
                        .executes(LiminalCommands::setWeight))))
            // /liminal conn add|cancel|remove|id|clear
            .then(Commands.literal("conn")
                .then(Commands.literal("add")
                    .then(wordArg("id").executes(LiminalCommands::connAdd)))
                .then(Commands.literal("cancel").executes(LiminalCommands::connCancel))
                .then(Commands.literal("remove")
                    .then(moduleArg().then(indexArg().executes(LiminalCommands::connRemove))))
                .then(Commands.literal("id")
                    .then(moduleArg().then(indexArg().then(wordArg("id").executes(LiminalCommands::connId)))))
                .then(Commands.literal("clear")
                    .then(moduleArg().executes(LiminalCommands::connClear))))
            // /liminal link <idA> <idB> <вес>
            .then(Commands.literal("link")
                .then(wordArg("a")
                    .then(wordArg("b")
                        .then(Commands.argument("weight", IntegerArgumentType.integer(0, 1000))
                            .executes(LiminalCommands::link)))))
            // /liminal unlink <idA> <idB>
            .then(Commands.literal("unlink")
                .then(wordArg("a")
                    .then(wordArg("b").executes(LiminalCommands::unlink))))
            // /liminal rules
            .then(Commands.literal("rules").executes(LiminalCommands::rules))
            // /liminal dim set <слот> <пак> | list
            .then(Commands.literal("dim")
                .then(Commands.literal("set")
                    .then(wordArg("slot").suggests(SLOT_NAMES)
                        .then(wordArg("pack").suggests(PACK_NAMES).executes(LiminalCommands::dimSet))))
                .then(Commands.literal("list").executes(LiminalCommands::dimList)))
            // /liminal go <слот>
            .then(Commands.literal("go")
                .then(wordArg("slot").suggests(GO_NAMES).executes(LiminalCommands::goLevel)))
            // /liminal pack list | use <пак> | create <пак>
            .then(Commands.literal("pack")
                .then(Commands.literal("list").executes(LiminalCommands::packList))
                .then(Commands.literal("use")
                    .then(wordArg("pack").suggests(PACK_NAMES).executes(LiminalCommands::packUse)))
                .then(Commands.literal("create")
                    .then(wordArg("pack").executes(LiminalCommands::packCreate))))
            // /liminal content
            .then(Commands.literal("content").executes(LiminalCommands::contentScan))
            // /liminal filler <блок>
            .then(Commands.literal("filler")
                .then(Commands.argument("block", BlockStateArgument.block(buildContext))
                    .executes(LiminalCommands::filler)))
            // /liminal grow <число модулей> [стартовый модуль [seed]]
            .then(Commands.literal("grow")
                .then(Commands.argument("count", IntegerArgumentType.integer(1, MAX_GROW))
                    .executes(LiminalCommands::growRandom)
                    .then(Commands.argument("start", StringArgumentType.word()).suggests(MODULE_NAMES)
                        .executes(LiminalCommands::growStart)
                        .then(Commands.argument("seed", LongArgumentType.longArg())
                            .executes(LiminalCommands::growSeeded)))))
            // /liminal generate <ширина> <глубина> [seed | open]
            .then(Commands.literal("generate")
                .then(Commands.argument("width", IntegerArgumentType.integer(1, MAX_GRID))
                    .then(Commands.argument("depth", IntegerArgumentType.integer(1, MAX_GRID))
                        .executes(LiminalCommands::generateRandom)
                        .then(Commands.literal("open").executes(LiminalCommands::generateOpen))
                        .then(Commands.argument("seed", LongArgumentType.longArg())
                            .executes(LiminalCommands::generateSeeded)))));
    }

    // ---------- Вспомогательное ----------

    private static int fail(CommandSourceStack source, String message) {
        source.sendFailure(Component.literal(message));
        return 0;
    }

    private static void ok(CommandSourceStack source, String message) {
        source.sendSuccess(() -> Component.literal(message), false);
    }

    /** Изменение настроек модуля: вернуть null, если всё хорошо, или текст ошибки. */
    private interface MetaAction {
        String apply(ModuleMeta meta);
    }

    // Загрузить настройки, изменить, сохранить и показать обновлённую панель
        private static int editMeta(CommandSourceStack source, String name, MetaAction action) {
        if (!Files.exists(moduleFile(name))) {
            return fail(source, "Модуль '" + name + "' не найден");
        }
        UndoManager.Snapshot before = UndoManager.snapshot(metaFile(name));
        try {
            ModuleMeta meta = metaFor(name);
            String error = action.apply(meta);
            if (error != null) {
                return fail(source, error);
            }
            meta.save(metaFile(name));
        } catch (IOException e) {
            return fail(source, "Не удалось сохранить настройки: " + e.getMessage());
        }
        UndoManager.pushFiles(source, "настройки модуля '" + name + "'", before);
        sendMenu(source, name);
        return 1;
    }

    // ---------- Команды: сохранение, вставка, редактирование ----------

    private static int save(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        CommandSourceStack source = ctx.getSource();
        ServerLevel level = source.getLevel();

        ServerPlayer player = source.getPlayerOrException();
        WandHandler.Selection selection = WandHandler.selectionOf(player);
        if (selection == null || selection.pos1 == null || selection.pos2 == null) {
            return fail(source, "Сначала выдели область жезлом: /liminal wand, ЛКМ = первый угол, ПКМ = второй");
        }
        BlockPos a = selection.pos1;
        BlockPos b = selection.pos2;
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

        StructureTemplate template = new StructureTemplate();
        template.fillFromWorld(level, origin, size, false, List.of());

        CompoundTag tag = template.save(new CompoundTag());
        tag.putInt(ANCHOR_X, anchorX);
        tag.putInt(ANCHOR_Y, anchorY);
        tag.putInt(ANCHOR_Z, anchorZ);
        UndoManager.Snapshot oldNbt = UndoManager.snapshot(moduleFile(name));
        UndoManager.Snapshot oldJson = UndoManager.snapshot(metaFile(name));
        try {
            Files.createDirectories(modulesDir());
            NbtIo.writeCompressed(tag, moduleFile(name));

            // Настройки (стыки и т.д.) при пересохранении не теряем, обновляем только размер
            ModuleMeta meta = ModuleMeta.load(metaFile(name));
            meta.sizeX = size.getX();
            meta.sizeY = size.getY();
            meta.sizeZ = size.getZ();
            meta.save(metaFile(name));
        } catch (IOException e) {
            return fail(source, "Не удалось сохранить: " + e.getMessage());
        }

        UndoManager.pushFiles(source, "сохранение модуля '" + name + "'", oldNbt, oldJson);
        WandHandler.setTarget(player, name);
        sendMenu(source, name);
        return 1;
    }

    private record Placed(BlockPos origin, Vec3i size) {}

    // Ставит модуль так, что игрок оказывается там же относительно него, где стоял при сохранении.
    // При ошибке сообщает о ней игроку и возвращает null
    private static Placed placeModule(CommandSourceStack source, String name) {
        ServerLevel level = source.getLevel();
        if (!Files.exists(moduleFile(name))) {
            fail(source, "Модуль '" + name + "' не найден");
            return null;
        }

        StructureTemplate template;
        int anchorX;
        int anchorY;
        int anchorZ;
        try {
            LoadedModule module = readModule(name);
            template = module.template();
            // Старые модули без якоря получат 0 0 0
            anchorX = module.tag().getIntOr(ANCHOR_X, 0);
            anchorY = module.tag().getIntOr(ANCHOR_Y, 0);
            anchorZ = module.tag().getIntOr(ANCHOR_Z, 0);
        } catch (IOException e) {
            fail(source, "Не удалось прочитать: " + e.getMessage());
            return null;
        }

        BlockPos feet = BlockPos.containing(source.getPosition());
        BlockPos pos = feet.offset(-anchorX, -anchorY, -anchorZ);

        // Запоминаем, что было на этом месте, чтобы /liminal undo мог вернуть
        StructureTemplate backup = UndoManager.capture(level, pos, template.getSize());

        boolean placed = template.placeInWorld(
            level, pos, pos, new StructurePlaceSettings(), level.getRandom(), Block.UPDATE_CLIENTS);
        if (!placed) {
            fail(source, "Не удалось поставить модуль '" + name + "'");
            return null;
        }
        UndoManager.pushBlocks(source, "вставка модуля '" + name + "'", level, pos, template.getSize(), backup);
        return new Placed(pos, template.getSize());
    }

    private static int place(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        String name = StringArgumentType.getString(ctx, "name");
        Placed placed = placeModule(source, name);
        if (placed == null) {
            return 0;
        }
        Vec3i size = placed.size();
        ok(source, "Модуль '" + name + "' поставлен (" + size.getX() + "x" + size.getY() + "x" + size.getZ() + ")");
        return 1;
    }

    private static int edit(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        CommandSourceStack source = ctx.getSource();
        ServerPlayer player = source.getPlayerOrException();
        String name = StringArgumentType.getString(ctx, "name");

        Placed placed = placeModule(source, name);
        if (placed == null) {
            return 0;
        }
        Vec3i size = placed.size();
        BlockPos origin = placed.origin();
        WandHandler.selectArea(player, origin,
            origin.offset(size.getX() - 1, size.getY() - 1, size.getZ() - 1), name);
        sendMenu(source, name);
        return 1;
    }

    private static int list(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        try {
            List<String> names = moduleNames();
            if (names.isEmpty()) {
                ok(source, "Сохранённых модулей пока нет");
            } else {
                ok(source, "Модули: " + String.join(", ", names));
            }
            return names.size();
        } catch (IOException e) {
            return fail(source, "Не удалось прочитать папку: " + e.getMessage());
        }
    }

    // ---------- Команды: настройки модуля ----------

    private static int menu(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        String name = StringArgumentType.getString(ctx, "name");
        if (!Files.exists(moduleFile(name))) {
            return fail(source, "Модуль '" + name + "' не найден");
        }
        sendMenu(source, name);
        return 1;
    }

    private static int rotate(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        boolean allow = BoolArgumentType.getBool(ctx, "allow");
        return editMeta(ctx.getSource(), name, meta -> {
            meta.allowRotation = allow;
            return null;
        });
    }

    private static int setWeight(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        int value = IntegerArgumentType.getInteger(ctx, "value");
        return editMeta(ctx.getSource(), name, meta -> {
            meta.weight = value;
            return null;
        });
    }

    // ---------- Команды: стыки ----------

    private static int connAdd(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        CommandSourceStack source = ctx.getSource();
        ServerPlayer player = source.getPlayerOrException();
        WandHandler.Selection s = WandHandler.selectionOf(player);
        if (s == null || s.pending == null || s.target == null) {
            return fail(source, "Нет отмеченного стыка. Возьми палку стыков (/liminal wand connect) и отметь два угла");
        }
        String id = StringArgumentType.getString(ctx, "id");
        Connector pending = s.pending;
        Connector connector = new Connector(pending.face, pending.u, pending.v, pending.w, pending.h, id);

        int result = editMeta(source, s.target, meta -> {
            if (meta.connectors.size() >= ModuleMeta.MAX_CONNECTORS) {
                return "Максимум " + ModuleMeta.MAX_CONNECTORS + " стыков на модуль";
            }
            for (int i = 0; i < meta.connectors.size(); i++) {
                if (meta.connectors.get(i).overlaps(connector)) {
                    return "Этот стык пересекается со стыком №" + (i + 1);
                }
            }
            meta.connectors.add(connector);
            return null;
        });
        if (result == 1) {
            s.connA = null;
            s.connB = null;
            s.pending = null;
        }
        return result;
    }

    private static int connCancel(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        WandHandler.Selection s = WandHandler.selectionOf(ctx.getSource().getPlayerOrException());
        if (s != null) {
            s.connA = null;
            s.connB = null;
            s.pending = null;
        }
        ok(ctx.getSource(), "Отмечено заново: отметь два угла стыка");
        return 1;
    }

    private static int connRemove(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        int index = IntegerArgumentType.getInteger(ctx, "index");
        return editMeta(ctx.getSource(), name, meta -> {
            if (index > meta.connectors.size()) {
                return "Стыка №" + index + " нет";
            }
            meta.connectors.remove(index - 1);
            return null;
        });
    }

    private static int connId(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        int index = IntegerArgumentType.getInteger(ctx, "index");
        String id = StringArgumentType.getString(ctx, "id");
        return editMeta(ctx.getSource(), name, meta -> {
            if (index > meta.connectors.size()) {
                return "Стыка №" + index + " нет";
            }
            meta.connectors.get(index - 1).id = id;
            return null;
        });
    }

    private static int connClear(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        return editMeta(ctx.getSource(), name, meta -> {
            meta.connectors.clear();
            return null;
        });
    }

    // ---------- Команды: правила стыковки ----------

    private static int link(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        String a = StringArgumentType.getString(ctx, "a");
        String b = StringArgumentType.getString(ctx, "b");
        int weight = IntegerArgumentType.getInteger(ctx, "weight");
        try {
            SocketRules rules = SocketRules.load(rulesFile());
            rules.link(a, b, weight);
            rules.save(rulesFile());
        } catch (IOException e) {
            return fail(source, "Не удалось сохранить правила: " + e.getMessage());
        }
        ok(source, "Правило: " + a + " <-> " + b + ", вес " + weight + (weight == 0 ? " (запрещено)" : ""));
        return 1;
    }

    private static int unlink(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        String a = StringArgumentType.getString(ctx, "a");
        String b = StringArgumentType.getString(ctx, "b");
        try {
            SocketRules rules = SocketRules.load(rulesFile());
            boolean removed = rules.unlink(a, b);
            if (!removed) {
                return fail(source, "Правила " + a + " <-> " + b + " нет");
            }
            rules.save(rulesFile());
        } catch (IOException e) {
            return fail(source, "Не удалось сохранить правила: " + e.getMessage());
        }
        ok(source, "Правило " + a + " <-> " + b + " удалено");
        return 1;
    }

    private static int rules(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        try {
            SocketRules rules = SocketRules.load(rulesFile());
            if (rules.all().isEmpty()) {
                ok(source, "Явных правил нет. По умолчанию ID стыкуется только с таким же ID (вес "
                    + SocketRules.DEFAULT_SELF_WEIGHT + ")");
                return 0;
            }
            StringBuilder sb = new StringBuilder("Правила стыковки:");
            for (Map.Entry<String, Map<String, Integer>> from : rules.all().entrySet()) {
                for (Map.Entry<String, Integer> to : from.getValue().entrySet()) {
                    sb.append("\n  ").append(from.getKey()).append(" <-> ").append(to.getKey())
                        .append(": ").append(to.getValue());
                }
            }
            ok(source, sb.toString());
            return rules.all().size();
        } catch (IOException e) {
            return fail(source, "Не удалось прочитать правила: " + e.getMessage());
        }
    }

    // ---------- Команда: генерация ----------

    private static int generateRandom(CommandContext<CommandSourceStack> ctx) {
        return generate(ctx, new Random().nextLong(), true);
    }

    private static int generateOpen(CommandContext<CommandSourceStack> ctx) {
        return generate(ctx, new Random().nextLong(), false);
    }

    private static int generateSeeded(CommandContext<CommandSourceStack> ctx) {
        return generate(ctx, LongArgumentType.getLong(ctx, "seed"), true);
    }

    private static int generate(CommandContext<CommandSourceStack> ctx, long seed, boolean closedBorders) {
        CommandSourceStack source = ctx.getSource();
        ServerLevel level = source.getLevel();
        int width = IntegerArgumentType.getInteger(ctx, "width");
        int depth = IntegerArgumentType.getInteger(ctx, "depth");

        try {
            SocketRules rules = SocketRules.load(rulesFile());

            // 1. Собираем все модули с их настройками
            Map<String, ModuleMeta> metas = new LinkedHashMap<>();
            for (String name : moduleNames()) {
                metas.put(name, metaFor(name));
            }

            // 2. Размер ячейки = самый частый размер среди модулей, квадратных в плане
            Map<Integer, Integer> sizeCounts = new HashMap<>();
            for (ModuleMeta m : metas.values()) {
                if (m.sizeX > 0 && m.sizeX == m.sizeZ) {
                    sizeCounts.merge(m.sizeX, 1, Integer::sum);
                }
            }
            if (sizeCounts.isEmpty()) {
                return fail(source, "Нет подходящих модулей: нужны модули, квадратные в плане (например 16x7x16)");
            }
            int cell = 0;
            int best = 0;
            for (Map.Entry<Integer, Integer> e : sizeCounts.entrySet()) {
                if (e.getValue() > best) {
                    best = e.getValue();
                    cell = e.getKey();
                }
            }

            List<GridGenerator.Piece> pieces = new ArrayList<>();
            List<String> skipped = new ArrayList<>();
            for (Map.Entry<String, ModuleMeta> e : metas.entrySet()) {
                ModuleMeta m = e.getValue();
                if (m.sizeX == cell && m.sizeZ == cell) {
                    pieces.add(new GridGenerator.Piece(e.getKey(), m.connectors, m.allowRotation, m.weight));
                } else {
                    skipped.add(e.getKey());
                }
            }

            // 3. Решаем, какой модуль и с каким поворотом стоит в каждой ячейке
            GridGenerator.Cell[][] grid = GridGenerator.generate(
                pieces, rules, cell, width, depth, closedBorders, new Random(seed), MAX_STEPS);
            if (grid == null) {
                return fail(source, "Не удалось собрать сетку: не нашлось набора, где все стыки совпадают. "
                    + "Проверь стыки (/liminal menu имя), правила (/liminal rules), добавь модули"
                    + (closedBorders ? " с глухими стенами для краёв или попробуй: /liminal generate "
                    + width + " " + depth + " open" : ""));
            }

            // 4. Ставим модули в мир. Сетка растёт от игрока на восток (+X) и юг (+Z)
            Map<String, StructureTemplate> templates = new HashMap<>();
            BlockPos base = BlockPos.containing(source.getPosition());

            // Запоминаем, что было на этом месте, чтобы /liminal undo мог вернуть
            int maxHeight = 1;
            for (GridGenerator.Piece p : pieces) {
                maxHeight = Math.max(maxHeight, metas.get(p.name()).sizeY);
            }
            Vec3i gridSize = new Vec3i(width * cell, maxHeight, depth * cell);
            StructureTemplate backup = UndoManager.capture(level, base, gridSize);
            for (int x = 0; x < width; x++) {
                for (int z = 0; z < depth; z++) {
                    GridGenerator.Cell c = grid[x][z];
                    StructureTemplate template = templates.get(c.name());
                    if (template == null) {
                        template = readModule(c.name()).template();
                        templates.put(c.name(), template);
                    }
                    int rot = c.rotation();
                    BlockPos origin = base.offset(
                        x * cell + SHIFT_X[rot] * (cell - 1),
                        0,
                        z * cell + SHIFT_Z[rot] * (cell - 1));
                    StructurePlaceSettings settings = new StructurePlaceSettings().setRotation(ROTATIONS[rot]);
                    template.placeInWorld(level, origin, origin, settings, level.getRandom(), Block.UPDATE_CLIENTS);
                }
            }

            UndoManager.pushBlocks(source, "генерация " + width + "x" + depth, level, base, gridSize, backup);
            String skippedNote = skipped.isEmpty() ? "" : "; пропущены (другой размер): " + String.join(", ", skipped);
            ok(source, "Собрано " + width + "x" + depth + " ячеек по " + cell + " блоков, seed " + seed
                + (closedBorders ? "" : ", края открыты") + skippedNote);
            return width * depth;
        } catch (IOException e) {
            return fail(source, "Ошибка: " + e.getMessage());
        }
    }

    // ---------- Импорт .litematic ----------

    // Имена файлов .litematic в папке импорта (без расширения)
    private static List<String> importableFiles() throws IOException {
        if (!Files.exists(importDir())) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(importDir())) {
            return files
                .map(p -> p.getFileName().toString())
                .filter(n -> n.endsWith(".litematic"))
                .map(n -> n.substring(0, n.length() - ".litematic".length()))
                .sorted()
                .toList();
        }
    }

    private static int importDefault(CommandContext<CommandSourceStack> ctx) {
        return importFile(ctx, null);
    }

    private static int importNamed(CommandContext<CommandSourceStack> ctx) {
        return importFile(ctx, StringArgumentType.getString(ctx, "name"));
    }

    private static int importFile(CommandContext<CommandSourceStack> ctx, String explicitName) {
        CommandSourceStack source = ctx.getSource();
        String file = StringArgumentType.getString(ctx, "file");
        String fileName = file.endsWith(".litematic") ? file : file + ".litematic";
        Path path = importDir().resolve(fileName).normalize();

        if (!path.startsWith(importDir().normalize()) || !Files.exists(path)) {
            return fail(source, "Файл не найден. Положи .litematic в папку: " + importDir());
        }

        // Имя модуля: либо заданное, либо имя файла, в котором оставлены только латиница, цифры и _ . -
        String name = explicitName;
        if (name == null) {
            String base = fileName.substring(0, fileName.length() - ".litematic".length());
            name = base.replaceAll("[^A-Za-z0-9_.-]", "_");
            if (name.replace("_", "").isEmpty()) {
                return fail(source, "Из такого имени файла не получается имя модуля. "
                    + "Укажи своё: /liminal import \"" + file + "\" имя");
            }
        }

        try {
            LitematicImporter.Result result = LitematicImporter.read(path);
            UndoManager.Snapshot oldNbt = UndoManager.snapshot(moduleFile(name));
            UndoManager.Snapshot oldJson = UndoManager.snapshot(metaFile(name));
            Files.createDirectories(modulesDir());
            NbtIo.writeCompressed(result.structure(), moduleFile(name));

            // Размер обновляем, стыки (если модуль с таким именем уже был) сохраняем
            ModuleMeta meta = ModuleMeta.load(metaFile(name));
            meta.sizeX = result.sizeX();
            meta.sizeY = result.sizeY();
            meta.sizeZ = result.sizeZ();
            meta.save(metaFile(name));

             UndoManager.pushFiles(source, "импорт '" + name + "'", oldNbt, oldJson);
            String warning = "";
            if (result.fileDataVersion() != 0 && result.fileDataVersion() != result.currentDataVersion()) {
                warning = "\nВнимание: схема сделана на другой версии игры, часть блоков может стать воздухом";
            }
            ok(source, "Импортировано: '" + name + "' (" + result.sizeX() + "x" + result.sizeY() + "x" + result.sizeZ()
                + "). Разметить стыки: /liminal edit " + name + warning);
        } catch (IOException e) {
            return fail(source, "Не удалось импортировать: " + e.getMessage());
        }
        return 1;
    }

    // ---------- Панели в чате ----------

    private static String faceTitle(int face) {
        return face >= 0 && face < FACE_TITLES.length ? FACE_TITLES[face] : "?";
    }

    // Все ID стыков, которые уже где-то используются (для кнопок быстрого выбора)
    private static List<String> knownIds() {
        TreeSet<String> ids = new TreeSet<>();
        try {
            for (String n : moduleNames()) {
                for (Connector c : ModuleMeta.load(metaFile(n)).connectors) {
                    ids.add(c.id);
                }
            }
            SocketRules rules = SocketRules.load(rulesFile());
            for (Map.Entry<String, Map<String, Integer>> e : rules.all().entrySet()) {
                ids.add(e.getKey());
                ids.addAll(e.getValue().keySet());
            }
        } catch (IOException ignored) {
            // без подсказок тоже можно
        }
        return new ArrayList<>(ids);
    }

    private static MutableComponent button(String label, int color, ClickEvent event) {
        return Component.literal("[" + label + "] ")
            .withStyle(Style.EMPTY.withColor(color).withClickEvent(event));
    }

    /** Панель выбора ID для только что отмеченного стыка. */
    public static MutableComponent pendingPanel(Connector c) {
        String shape = c.shape();
        MutableComponent text = Component.literal(
            "Стык " + shape + ", грань: " + faceTitle(c.face).toLowerCase() + ", сдвиг " + c.u + ", высота " + c.v
                + "\nВыбери ID (по умолчанию форма): ").withStyle(ChatFormatting.GOLD);

        text.append(button(shape, WandHandler.colorFor(shape), new ClickEvent.RunCommand("/liminal conn add " + shape)));
        int shown = 0;
        for (String id : knownIds()) {
            if (id.equals(shape) || shown >= 8) {
                continue;
            }
            text.append(button(id, WandHandler.colorFor(id), new ClickEvent.RunCommand("/liminal conn add " + id)));
            shown++;
        }
        text.append(button("свой...", 0xAAAAAA, new ClickEvent.SuggestCommand("/liminal conn add ")));
        text.append(button("отметить заново", 0xFF5555, new ClickEvent.RunCommand("/liminal conn cancel")));
        return text;
    }

    private static void sendMenu(CommandSourceStack source, String name) {
        ModuleMeta m;
        try {
            m = metaFor(name);
        } catch (IOException e) {
            fail(source, "Не удалось прочитать настройки: " + e.getMessage());
            return;
        }

        MutableComponent text = Component.literal(
            "━━ Модуль '" + name + "'  " + m.sizeX + "x" + m.sizeY + "x" + m.sizeZ + " ━━")
            .withStyle(ChatFormatting.GOLD);

        text.append(Component.literal("\nСтыки (" + m.connectors.size() + " из " + ModuleMeta.MAX_CONNECTORS + "):"));
        if (m.connectors.isEmpty()) {
            text.append(Component.literal("\n  пока нет: модуль считается глухой стеной со всех сторон"));
        }
        for (int i = 0; i < m.connectors.size(); i++) {
            Connector c = m.connectors.get(i);
            int number = i + 1;
            text.append(Component.literal("\n" + number + ". " + faceTitle(c.face) + " " + c.w + "x" + c.h
                + " (сдвиг " + c.u + ", высота " + c.v + ")  ID: "));
            text.append(Component.literal(c.id + "  ")
                .withStyle(Style.EMPTY.withColor(WandHandler.colorFor(c.id)).withBold(true)));
            text.append(button("ID...", 0xAAAAAA, new ClickEvent.SuggestCommand("/liminal conn id " + name + " " + number + " ")));
            text.append(button("удалить", 0xFF5555, new ClickEvent.RunCommand("/liminal conn remove " + name + " " + number)));
        }

        text.append(Component.literal("\nВращение: " + (m.allowRotation ? "да" : "нет") + "   "));
        text.append(button("переключить", 0x55FFFF,
            new ClickEvent.RunCommand("/liminal rotate " + name + " " + !m.allowRotation)));
        text.append(Component.literal("\nВес: " + m.weight + "   "));
        text.append(button("изменить", 0x55FFFF, new ClickEvent.SuggestCommand("/liminal weight " + name + " ")));
        text.append(Component.literal("\nДобавить стык: /liminal wand connect, затем ЛКМ и ПКМ на внешней грани области")
            .withStyle(ChatFormatting.GRAY));

        source.sendSuccess(() -> text, false);
    }
    // ---------- Свободный рост ----------

    private static final int MAX_GROW = 300;
    private static final long MAX_FILL_VOLUME = 4_000_000L;

    private static Path settingsFile() {
        return liminalDir().resolve("settings.json");
    }

    private static int filler(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        BlockInput input = BlockStateArgument.getBlock(ctx, "block");
        String id = BuiltInRegistries.BLOCK.getKey(input.getState().getBlock()).toString();
        try {
            LevelConfig config = LevelConfig.load(levelFile());
            config.filler = id;
            config.save(levelFile());
        } catch (IOException e) {
            return fail(source, "Не удалось сохранить настройки: " + e.getMessage());
        }
        ok(source, "Заполнитель пустот: " + id);
        return 1;
    }

    private static int growRandom(CommandContext<CommandSourceStack> ctx) {
        return grow(ctx, new Random().nextLong(), null);
    }

    private static int growStart(CommandContext<CommandSourceStack> ctx) {
        return grow(ctx, new Random().nextLong(), StringArgumentType.getString(ctx, "start"));
    }

    private static int growSeeded(CommandContext<CommandSourceStack> ctx) {
        return grow(ctx, LongArgumentType.getLong(ctx, "seed"), StringArgumentType.getString(ctx, "start"));
    }

    private static int grow(CommandContext<CommandSourceStack> ctx, long seed, String startName) {
        CommandSourceStack source = ctx.getSource();
        ServerLevel level = source.getLevel();
        int count = IntegerArgumentType.getInteger(ctx, "count");

        try {
            SocketRules rules = SocketRules.load(rulesFile());

            List<GrowthGenerator.Piece> pieces = new ArrayList<>();
            for (String name : moduleNames()) {
                ModuleMeta m = metaFor(name);
                pieces.add(new GrowthGenerator.Piece(
                    name, m.sizeX, m.sizeY, m.sizeZ, m.connectors, m.allowRotation, m.weight));
            }
            if (startName != null && pieces.stream().noneMatch(p -> p.name().equals(startName))) {
                return fail(source, "Модуль '" + startName + "' не найден");
            }

            GrowthGenerator.Result result = GrowthGenerator.grow(pieces, rules, startName, count, new Random(seed));
            if (result == null) {
                return fail(source, "Не с чего начинать: нужен модуль хотя бы с одним стыком (/liminal menu имя)");
            }
            List<GrowthGenerator.Placement> placements = result.placements();

            // Общая коробка всей структуры (координаты относительно стартового модуля)
            int minX = Integer.MAX_VALUE;
            int minY = Integer.MAX_VALUE;
            int minZ = Integer.MAX_VALUE;
            int maxX = Integer.MIN_VALUE;
            int maxY = Integer.MIN_VALUE;
            int maxZ = Integer.MIN_VALUE;
            for (GrowthGenerator.Placement p : placements) {
                minX = Math.min(minX, p.x());
                minY = Math.min(minY, p.y());
                minZ = Math.min(minZ, p.z());
                maxX = Math.max(maxX, p.x() + p.dx());
                maxY = Math.max(maxY, p.y() + p.dy());
                maxZ = Math.max(maxZ, p.z() + p.dz());
            }
            BlockPos base = BlockPos.containing(source.getPosition());
            BlockPos origin = base.offset(minX, minY, minZ);
            Vec3i size = new Vec3i(maxX - minX, maxY - minY, maxZ - minZ);

            // Запоминаем, что было на этом месте, чтобы /liminal undo мог вернуть
            StructureTemplate backup = UndoManager.capture(level, origin, size);

            // Ставим модули. Повёрнутую структуру нужно сдвинуть, потому что она вращается вокруг своего угла
            Map<String, StructureTemplate> templates = new HashMap<>();
            for (GrowthGenerator.Placement p : placements) {
                StructureTemplate template = templates.get(p.name());
                if (template == null) {
                    template = readModule(p.name()).template();
                    templates.put(p.name(), template);
                }
                Vec3i s = template.getSize();
                int rot = p.rotation();
                int shiftX = rot == 1 ? s.getZ() - 1 : (rot == 2 ? s.getX() - 1 : 0);
                int shiftZ = rot == 2 ? s.getZ() - 1 : (rot == 3 ? s.getX() - 1 : 0);
                BlockPos pos = base.offset(p.x() + shiftX, p.y(), p.z() + shiftZ);
                StructurePlaceSettings settings = new StructurePlaceSettings().setRotation(ROTATIONS[rot]);
                template.placeInWorld(level, pos, pos, settings, level.getRandom(), Block.UPDATE_CLIENTS);
            }

            long filled = fillVoids(level, base, placements, minX, minY, minZ, size);

            UndoManager.pushBlocks(source, "рост структуры (" + placements.size() + " модулей)",
                level, origin, size, backup);

            ok(source, "Выросло " + placements.size() + " из " + count + " модулей, тупиков: " + result.deadEnds()
                + ", seed " + seed
                + (filled >= 0 ? ", заполнено пустот: " + filled + " блоков" : ", пустоты не заполнены (область слишком большая)"));
            return placements.size();
        } catch (IOException e) {
            return fail(source, "Ошибка: " + e.getMessage());
        }
    }

    // Заполняет блоками всё свободное место внутри коробки структуры; возвращает число блоков или -1
    private static long fillVoids(ServerLevel level, BlockPos base, List<GrowthGenerator.Placement> placements,
                                  int minX, int minY, int minZ, Vec3i size) throws IOException {
        long volume = (long) size.getX() * size.getY() * size.getZ();
        if (volume > MAX_FILL_VOLUME) {
            return -1;
        }

        LevelConfig config = LevelConfig.load(levelFile());
        Identifier id = Identifier.tryParse(config.filler);
        Block block = id == null ? Blocks.STONE : BuiltInRegistries.BLOCK.getOptional(id).orElse(Blocks.STONE);
        BlockState state = block.defaultBlockState();

        int sx = size.getX();
        int sy = size.getY();
        int sz = size.getZ();
        boolean[] occupied = new boolean[(int) volume];
        for (GrowthGenerator.Placement p : placements) {
            for (int x = p.x(); x < p.x() + p.dx(); x++) {
                for (int y = p.y(); y < p.y() + p.dy(); y++) {
                    for (int z = p.z(); z < p.z() + p.dz(); z++) {
                        occupied[((x - minX) * sy + (y - minY)) * sz + (z - minZ)] = true;
                    }
                }
            }
        }

        long filled = 0;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int x = 0; x < sx; x++) {
            for (int y = 0; y < sy; y++) {
                for (int z = 0; z < sz; z++) {
                    if (!occupied[(x * sy + y) * sz + z]) {
                        pos.set(base.getX() + minX + x, base.getY() + minY + y, base.getZ() + minZ + z);
                        level.setBlock(pos, state, Block.UPDATE_CLIENTS);
                        filled++;
                    }
                }
            }
        }
        return filled;
    }
    // ---------- Паки ----------

    private static final SuggestionProvider<CommandSourceStack> PACK_NAMES = (ctx, builder) -> {
        try {
            return SharedSuggestionProvider.suggest(Packs.list(liminalDir()), builder);
        } catch (IOException e) {
            return builder.buildFuture();
        }
    };

    private static int packList(CommandContext<CommandSourceStack> ctx) {
        try {
            List<String> names = new ArrayList<>();
            for (String name : Packs.list(liminalDir())) {
                names.add(name.equals(activePack) ? name + " (активный)" : name);
            }
            ok(ctx.getSource(), "Паки: " + String.join(", ", names));
            return names.size();
        } catch (IOException e) {
            return fail(ctx.getSource(), "Не удалось прочитать папку паков: " + e.getMessage());
        }
    }

    /** /liminal content: проверяет контент всех паков и показывает найденное и проблемы. */
    private static int contentScan(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        List<String> names;
        try {
            names = Packs.list(liminalDir());
        } catch (IOException e) {
            return fail(source, "Не удалось прочитать папку паков: " + e.getMessage());
        }
        int packsWithContent = 0;
        List<String> problems = new ArrayList<>();
        for (String name : names) {
            ContentScanner.Result r = ContentScanner.scan(Packs.packDir(liminalDir(), name));
            if (!r.hasContent) {
                continue;
            }
            packsWithContent++;
            ok(source, "Пак " + name + " (" + r.namespace + "): блоков " + r.blocks + ", предметов " + r.items
                + ", моделей " + r.models + ", текстур " + r.textures
                + ", ошибок " + r.errors.size() + ", предупреждений " + r.warnings.size());
            for (String e : r.errors) {
                problems.add("[ошибка] " + name + ": " + e);
            }
            for (String w : r.warnings) {
                problems.add("[внимание] " + name + ": " + w);
            }
        }
        if (packsWithContent == 0) {
            ok(source, "Паков с контентом нет. Нужен liminal/packs/<пак>/pack.json");
            return 0;
        }
        for (String p : problems) {
            CustomLiminalEngine.LOGGER.warn("content: " + p);
        }
        int shown = Math.min(problems.size(), 12);
        for (int i = 0; i < shown; i++) {
            if (problems.get(i).startsWith("[ошибка]")) {
                fail(source, problems.get(i));
            } else {
                ok(source, problems.get(i));
            }
        }
        if (problems.size() > shown) {
            ok(source, "...и ещё " + (problems.size() - shown) + ", полный список в logs/latest.log");
        }
        return packsWithContent;
    }

    private static int packUse(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        String pack = StringArgumentType.getString(ctx, "pack");
        if (!Files.isDirectory(Packs.packDir(liminalDir(), pack))) {
            return fail(source, "Пака '" + pack + "' нет. Создай: /liminal pack create " + pack);
        }
        return selectPack(source, pack, "Активный пак: ");
    }

    private static int packCreate(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        String pack = StringArgumentType.getString(ctx, "pack");
        if (!Packs.validName(pack)) {
            return fail(source, "Имя пака: только латиница, цифры и _ . -");
        }
        try {
            Packs.create(liminalDir(), pack);
        } catch (IOException e) {
            return fail(source, "Не удалось создать пак: " + e.getMessage());
        }
        return selectPack(source, pack, "Пак создан и выбран: ");
    }

    private static int selectPack(CommandSourceStack source, String pack, String message) {
        try {
            Settings settings = Settings.load(settingsFile());
            settings.activePack = pack;
            settings.save(settingsFile());
        } catch (IOException e) {
            return fail(source, "Не удалось сохранить настройки: " + e.getMessage());
        }
        activePack = pack;
        ok(source, message + pack + ". Теперь все команды работают с его модулями, правилами и заполнителем");
        return 1;
    }
    // ---------- Измерения ----------

    private static final List<String> SLOTS = List.of("level_1", "level_2", "level_3", "level_4");

    private static final SuggestionProvider<CommandSourceStack> SLOT_NAMES =
        (ctx, builder) -> SharedSuggestionProvider.suggest(SLOTS, builder);

    private static int dimSet(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        String slot = StringArgumentType.getString(ctx, "slot");
        String pack = StringArgumentType.getString(ctx, "pack");
        if (!SLOTS.contains(slot)) {
            return fail(source, "Слоты: " + String.join(", ", SLOTS));
        }
        if (!Files.isDirectory(Packs.packDir(liminalDir(), pack))) {
            return fail(source, "Пака '" + pack + "' нет");
        }
        try {
            Settings settings = Settings.load(settingsFile());
            settings.dimensions.put(slot, pack);
            settings.save(settingsFile());
        } catch (IOException e) {
            return fail(source, "Не удалось сохранить настройки: " + e.getMessage());
        }
        LevelManager.reset(slot);
        ok(source, "Измерение " + slot + " теперь строится из пака '" + pack
            + "'. Уже сгенерированные чанки не изменятся: для чистого результата используй новое измерение или мир");
        return 1;
    }

    private static int dimList(CommandContext<CommandSourceStack> ctx) {
        try {
            Settings settings = Settings.load(settingsFile());
            StringBuilder sb = new StringBuilder("Измерения:");
            for (String slot : SLOTS) {
                sb.append("\n  ").append(slot).append(" -> ").append(settings.dimensions.getOrDefault(slot, settings.activePack));
            }
            ok(ctx.getSource(), sb.toString());
            return SLOTS.size();
        } catch (IOException e) {
            return fail(ctx.getSource(), "Не удалось прочитать настройки: " + e.getMessage());
        }
    }

    private static final SuggestionProvider<CommandSourceStack> GO_NAMES = (ctx, builder) -> {
        List<String> names = new java.util.ArrayList<>(SLOTS);
        names.addAll(PackLevels.packNames());
        return SharedSuggestionProvider.suggest(names, builder);
    };

    /** /liminal go <слот или пак с уровнем> */
    private static int goLevel(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        CommandSourceStack source = ctx.getSource();
        source.getPlayerOrException();
        String arg = StringArgumentType.getString(ctx, "slot");
        String slot;
        String dimension;
        if (SLOTS.contains(arg)) {
            slot = arg;
            dimension = CustomLiminalEngine.MOD_ID + ":" + arg;
        } else {
            PackLevels.Entry level = PackLevels.byPack(arg);
            if (level == null) {
                return fail(source, "Нет такого слота или пака с уровнем: " + arg);
            }
            slot = level.slot();
            dimension = level.dimension();
        }
        net.minecraft.resources.Identifier dimId = net.minecraft.resources.Identifier.tryParse(dimension);
        MinecraftServer server = source.getServer();
        ServerLevel target = dimId == null ? null : server.getLevel(ResourceKey.create(Registries.DIMENSION, dimId));
        if (target == null) {
            return fail(source, "Измерения '" + dimension + "' в этом мире нет. Пак должен быть включён при создании мира (Датапаки)");
        }

        BlockPos spawn;
        try {
            spawn = LevelManager.forSlot(slot).spawnPos();
        } catch (IOException e) {
            return fail(source, "Не удалось подготовить уровень: " + e.getMessage());
        }

        int cx = spawn.getX() >> 4;
        int cz = spawn.getZ() >> 4;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                target.getChunk(cx + dx, cz + dz);
            }
        }
        server.getCommands().performPrefixedCommand(source, "execute in " + dimension
            + " run tp @s " + (spawn.getX() + 0.5) + " " + spawn.getY() + " " + (spawn.getZ() + 0.5));
        return 1;
    }

    private static int go(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        CommandSourceStack source = ctx.getSource();
        source.getPlayerOrException();
        String slot = StringArgumentType.getString(ctx, "slot");
        MinecraftServer server = source.getServer();

        ServerLevel target = server.getLevel(ResourceKey.create(Registries.DIMENSION, CustomLiminalEngine.id(slot)));
        if (target == null) {
            return fail(source, "Измерения '" + slot + "' нет. Оно появляется только в мирах, созданных уже с модом");
        }

        BlockPos spawn;
        try {
            spawn = LevelManager.forSlot(slot).spawnPos();
        } catch (IOException e) {
            return fail(source, "Не удалось подготовить уровень: " + e.getMessage());
        }

        // Заранее генерируем чанки вокруг точки появления, чтобы игрок не упал в пустоту
        int cx = spawn.getX() >> 4;
        int cz = spawn.getZ() >> 4;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                target.getChunk(cx + dx, cz + dz);
            }
        }

        server.getCommands().performPrefixedCommand(source, "execute in " + CustomLiminalEngine.MOD_ID + ":" + slot
            + " run tp @s " + (spawn.getX() + 0.5) + " " + spawn.getY() + " " + (spawn.getZ() + 0.5));
        return 1;
    }
}