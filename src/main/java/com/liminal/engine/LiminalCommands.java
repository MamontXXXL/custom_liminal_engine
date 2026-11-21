package com.liminal.engine;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.server.level.ServerPlayer;
import java.util.TreeSet;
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

    // ---------- Пути ----------

    private static Path liminalDir() {
        return FabricLoader.getInstance().getGameDir().resolve("liminal");
    }

    public static Path modulesDir() {
        return liminalDir().resolve("modules");
    }

    private static Path moduleFile(String name) {
        return modulesDir().resolve(name + ".nbt");
    }

    private static Path metaFile(String name) {
        return modulesDir().resolve(name + ".json");
    }

    private static Path rulesFile() {
        return liminalDir().resolve("rules.json");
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

    // ---------- Подсказки ----------

    private static final SuggestionProvider<CommandSourceStack> MODULE_NAMES = (ctx, builder) -> {
        try {
            return SharedSuggestionProvider.suggest(moduleNames(), builder);
        } catch (IOException e) {
            return builder.buildFuture();
        }
    };

    private static final SuggestionProvider<CommandSourceStack> FACE_NAMES =
        (ctx, builder) -> SharedSuggestionProvider.suggest(List.of(ModuleMeta.FACES), builder);

    // ---------- Дерево команд ----------

    public static void register() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
            dispatcher.register(buildRoot())
        );
    }

    private static RequiredArgumentBuilder<CommandSourceStack, String> moduleArg() {
        return Commands.argument("name", StringArgumentType.word()).suggests(MODULE_NAMES);
    }

    private static RequiredArgumentBuilder<CommandSourceStack, String> wordArg(String name) {
        return Commands.argument(name, StringArgumentType.word());
    }

    private static LiteralArgumentBuilder<CommandSourceStack> buildRoot() {
        return Commands.literal("liminal")
            // /liminal save <имя>  (область берётся из жезла)
            .then(Commands.literal("save")
                .then(wordArg("name").executes(LiminalCommands::save)))
            // /liminal import <файл> [имя]
            .then(Commands.literal("import")
                .then(Commands.argument("file", StringArgumentType.string()).suggests(IMPORT_FILES)
                    .executes(LiminalCommands::importDefault)
                    .then(wordArg("name").executes(LiminalCommands::importNamed))))
            // /liminal menu <имя>
            .then(Commands.literal("menu")
                .then(moduleArg().executes(LiminalCommands::menu)))
            // /liminal place <имя>
            .then(Commands.literal("place")
                .then(moduleArg().executes(LiminalCommands::place)))
            // /liminal list
            .then(Commands.literal("list").executes(LiminalCommands::list))
            // /liminal info <имя>
            .then(Commands.literal("info")
                .then(moduleArg().executes(LiminalCommands::info)))
            // /liminal socket <имя> <грань> <id>
            .then(Commands.literal("socket")
                .then(moduleArg()
                    .then(wordArg("face").suggests(FACE_NAMES)
                        .then(wordArg("id").executes(LiminalCommands::socket)))))
            // /liminal sockets <имя> <север> <восток> <юг> <запад>
            .then(Commands.literal("sockets")
                .then(moduleArg()
                    .then(wordArg("north")
                        .then(wordArg("east")
                            .then(wordArg("south")
                                .then(wordArg("west").executes(LiminalCommands::sockets)))))))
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
            // /liminal generate <ширина> <глубина> [seed]
            .then(Commands.literal("generate")
                .then(Commands.argument("width", IntegerArgumentType.integer(1, MAX_GRID))
                    .then(Commands.argument("depth", IntegerArgumentType.integer(1, MAX_GRID))
                        .executes(LiminalCommands::generateRandom)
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

    private interface MetaEdit {
        void apply(ModuleMeta meta);
    }

    // Загрузить настройки модуля, изменить, сохранить
    private static int editMeta(CommandSourceStack source, String name, MetaEdit edit, String message) {
        if (!Files.exists(moduleFile(name))) {
            return fail(source, "Модуль '" + name + "' не найден");
        }
        try {
            ModuleMeta meta = metaFor(name);
            edit.apply(meta);
            meta.save(metaFile(name));
        } catch (IOException e) {
            return fail(source, "Не удалось сохранить настройки: " + e.getMessage());
        }
        sendMenu(source, name);
        return 1;
    }

    // ---------- Команды: сохранение и вставка ----------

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
        try {
            Files.createDirectories(modulesDir());
            NbtIo.writeCompressed(tag, moduleFile(name));

            // Настройки (сокеты и т.д.) при пересохранении не теряем, обновляем только размер
            ModuleMeta meta = ModuleMeta.load(metaFile(name));
            meta.sizeX = size.getX();
            meta.sizeY = size.getY();
            meta.sizeZ = size.getZ();
            meta.save(metaFile(name));
        } catch (IOException e) {
            return fail(source, "Не удалось сохранить: " + e.getMessage());
        }

        WandHandler.setTarget(player, name);
        sendMenu(source, name);
        return 1;
    }

    private static int place(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        ServerLevel level = source.getLevel();
        String name = StringArgumentType.getString(ctx, "name");

        if (!Files.exists(moduleFile(name))) {
            return fail(source, "Модуль '" + name + "' не найден");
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
            return fail(source, "Не удалось прочитать: " + e.getMessage());
        }

        // Левый нижний угол модуля = позиция игрока минус якорь
        BlockPos feet = BlockPos.containing(source.getPosition());
        BlockPos pos = feet.offset(-anchorX, -anchorY, -anchorZ);

        boolean placed = template.placeInWorld(
            level, pos, pos, new StructurePlaceSettings(), level.getRandom(), Block.UPDATE_CLIENTS);
        if (!placed) {
            return fail(source, "Не удалось поставить модуль '" + name + "'");
        }

        Vec3i size = template.getSize();
        ok(source, "Модуль '" + name + "' поставлен (" + size.getX() + "x" + size.getY() + "x" + size.getZ() + ")");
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

    private static int info(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        String name = StringArgumentType.getString(ctx, "name");
        if (!Files.exists(moduleFile(name))) {
            return fail(source, "Модуль '" + name + "' не найден");
        }
        try {
            ModuleMeta m = metaFor(name);
            ok(source, "Модуль '" + name + "' " + m.sizeX + "x" + m.sizeY + "x" + m.sizeZ
                + "\n  север: " + m.sockets[0] + ", восток: " + m.sockets[1]
                + ", юг: " + m.sockets[2] + ", запад: " + m.sockets[3]
                + "\n  вращение: " + (m.allowRotation ? "да" : "нет") + ", вес: " + m.weight);
            return 1;
        } catch (IOException e) {
            return fail(source, "Не удалось прочитать: " + e.getMessage());
        }
    }

    private static int socket(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        String name = StringArgumentType.getString(ctx, "name");
        String face = StringArgumentType.getString(ctx, "face");
        String id = StringArgumentType.getString(ctx, "id");

        int index = ModuleMeta.faceIndex(face);
        if (index < 0) {
            return fail(source, "Грань должна быть: north, east, south или west");
        }
        return editMeta(source, name, meta -> meta.sockets[index] = id,
            "Модуль '" + name + "': грань " + face + " = " + id);
    }

    private static int sockets(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        String name = StringArgumentType.getString(ctx, "name");
        String north = StringArgumentType.getString(ctx, "north");
        String east = StringArgumentType.getString(ctx, "east");
        String south = StringArgumentType.getString(ctx, "south");
        String west = StringArgumentType.getString(ctx, "west");

        return editMeta(source, name, meta -> {
            meta.sockets[0] = north;
            meta.sockets[1] = east;
            meta.sockets[2] = south;
            meta.sockets[3] = west;
        }, "Модуль '" + name + "': север=" + north + ", восток=" + east + ", юг=" + south + ", запад=" + west);
    }

    private static int rotate(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        boolean allow = BoolArgumentType.getBool(ctx, "allow");
        return editMeta(ctx.getSource(), name, meta -> meta.allowRotation = allow,
            "Модуль '" + name + "': вращение " + (allow ? "включено" : "выключено"));
    }

    private static int setWeight(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgumentType.getString(ctx, "name");
        int value = IntegerArgumentType.getInteger(ctx, "value");
        return editMeta(ctx.getSource(), name, meta -> meta.weight = value,
            "Модуль '" + name + "': вес " + value);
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
        return generate(ctx, new Random().nextLong());
    }

    private static int generateSeeded(CommandContext<CommandSourceStack> ctx) {
        return generate(ctx, LongArgumentType.getLong(ctx, "seed"));
    }

    private static int generate(CommandContext<CommandSourceStack> ctx, long seed) {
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
                    pieces.add(new GridGenerator.Piece(e.getKey(), m.sockets, m.allowRotation, m.weight));
                } else {
                    skipped.add(e.getKey());
                }
            }

            // 3. Решаем, какой модуль и с каким поворотом стоит в каждой ячейке
            GridGenerator.Cell[][] grid =
                GridGenerator.generate(pieces, rules, width, depth, new Random(seed), MAX_STEPS);
            if (grid == null) {
                return fail(source, "Не удалось собрать сетку: не нашлось набора, где все стыки совпадают. "
                    + "Проверь сокеты (/liminal info), правила (/liminal rules) и добавь больше модулей");
            }

            // 4. Ставим модули в мир. Сетка растёт от игрока на восток (+X) и юг (+Z)
            Map<String, StructureTemplate> templates = new HashMap<>();
            BlockPos base = BlockPos.containing(source.getPosition());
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

            String skippedNote = skipped.isEmpty() ? "" : "; пропущены (другой размер): " + String.join(", ", skipped);
            ok(source, "Собрано " + width + "x" + depth + " ячеек по " + cell + " блоков, seed " + seed + skippedNote);
            return width * depth;
        } catch (IOException e) {
            return fail(source, "Ошибка: " + e.getMessage());
        }
    }
    // ---------- Панель настроек в чате ----------

    private static final String[] FACE_TITLES = {"Север", "Восток", "Юг", "Запад"};

    /** Сокеты модуля для подсветки граней в мире; null, если прочитать не удалось. */
    public static String[] socketsOf(String name) {
        try {
            return ModuleMeta.load(metaFile(name)).sockets;
        } catch (IOException e) {
            return null;
        }
    }

    // Все ID сокетов, которые уже где-то используются (для кнопок быстрого выбора)
    private static List<String> knownSocketIds() {
        TreeSet<String> ids = new TreeSet<>();
        ids.add(ModuleMeta.NONE);
        try {
            for (String n : moduleNames()) {
                for (String id : ModuleMeta.load(metaFile(n)).sockets) {
                    ids.add(id);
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

    private static int menu(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        CommandSourceStack source = ctx.getSource();
        String name = StringArgumentType.getString(ctx, "name");
        if (!Files.exists(moduleFile(name))) {
            return fail(source, "Модуль '" + name + "' не найден");
        }
        WandHandler.setTarget(source.getPlayerOrException(), name);
        sendMenu(source, name);
        return 1;
    }

    private static MutableComponent button(String label, int color, ClickEvent event) {
        return Component.literal("[" + label + "] ")
            .withStyle(Style.EMPTY.withColor(color).withClickEvent(event));
    }

    private static void sendMenu(CommandSourceStack source, String name) {
        ModuleMeta m;
        try {
            m = metaFor(name);
        } catch (IOException e) {
            fail(source, "Не удалось прочитать настройки: " + e.getMessage());
            return;
        }

        List<String> ids = knownSocketIds();
        MutableComponent text = Component.literal(
            "━━ Модуль '" + name + "'  " + m.sizeX + "x" + m.sizeY + "x" + m.sizeZ + " ━━")
            .withStyle(ChatFormatting.GOLD);

        for (int i = 0; i < 4; i++) {
            String face = ModuleMeta.FACES[i];
            String current = m.sockets[i];
            text.append(Component.literal("\n" + FACE_TITLES[i] + ": "));
            text.append(Component.literal(current + "   ")
                .withStyle(Style.EMPTY.withColor(WandHandler.colorFor(current)).withBold(true)));
            int shown = 0;
            for (String id : ids) {
                if (id.equals(current) || shown >= 8) {
                    continue;
                }
                text.append(button(id, WandHandler.colorFor(id),
                    new ClickEvent.RunCommand("/liminal socket " + name + " " + face + " " + id)));
                shown++;
            }
            text.append(button("свой...", 0xAAAAAA,
                new ClickEvent.SuggestCommand("/liminal socket " + name + " " + face + " ")));
        }

        text.append(Component.literal("\nВращение: " + (m.allowRotation ? "да" : "нет") + "   "));
        text.append(button("переключить", 0x55FFFF,
            new ClickEvent.RunCommand("/liminal rotate " + name + " " + !m.allowRotation)));
        text.append(Component.literal("\nВес: " + m.weight + "   "));
        text.append(button("изменить", 0x55FFFF,
            new ClickEvent.SuggestCommand("/liminal weight " + name + " ")));

        source.sendSuccess(() -> text, false);
    }
    // ---------- Импорт .litematic ----------

    private static Path importDir() {
        return liminalDir().resolve("import");
    }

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
            Files.createDirectories(modulesDir());
            NbtIo.writeCompressed(result.structure(), moduleFile(name));

            // Настройки: размер обновляем, сокеты (если модуль с таким именем уже был) сохраняем
            ModuleMeta meta = ModuleMeta.load(metaFile(name));
            meta.sizeX = result.sizeX();
            meta.sizeY = result.sizeY();
            meta.sizeZ = result.sizeZ();
            meta.save(metaFile(name));

            String warning = "";
            if (result.fileDataVersion() != 0 && result.fileDataVersion() != result.currentDataVersion()) {
                warning = "\nВнимание: схема сделана на другой версии игры, часть блоков может стать воздухом";
            }
            ok(source, "Импортировано: '" + name + "' (" + result.sizeX() + "x" + result.sizeY() + "x" + result.sizeZ()
                + "). Проверить: /liminal place " + name + warning);
        } catch (IOException e) {
            return fail(source, "Не удалось импортировать: " + e.getMessage());
        }

        sendMenu(source, name);
        return 1;
    }
}