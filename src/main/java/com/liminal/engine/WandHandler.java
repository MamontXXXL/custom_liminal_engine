package com.liminal.engine;

import com.liminal.engine.core.Connector;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.AttackBlockCallback;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Жезл области (блейз-род): ЛКМ = первый угол, ПКМ = второй.
 * Жезл стыков (стержень бриза): ЛКМ и ПКМ отмечают два угла стыка на внешней грани области.
 * Всё рисуем частицами с сервера, поэтому клиентский код не нужен.
 */
public class WandHandler {

    public static class Selection {
        public BlockPos pos1;
        public BlockPos pos2;
        // Модуль, стыки которого показываем и редактируем в этой области
        public String target;
        // Два угла нового стыка и готовый прямоугольник, ожидающий выбора ID
        public BlockPos connA;
        public BlockPos connB;
        public Connector pending;
    }

    private static final Map<UUID, Selection> SELECTIONS = new HashMap<>();

    // Цвета для ID стыков: один и тот же ID всегда получает один и тот же цвет
    private static final int[] PALETTE = {
        0xFF5555, 0x55FF55, 0x5599FF, 0xFFFF55, 0xFF55FF, 0x55FFFF, 0xFFAA00, 0xAA77FF
    };

    public static int colorFor(String id) {
        return PALETTE[(id.hashCode() & 0x7fffffff) % PALETTE.length];
    }

    public static Selection selectionOf(ServerPlayer player) {
        return SELECTIONS.get(player.getUUID());
    }

    private static Selection selectionFor(ServerPlayer player) {
        return SELECTIONS.computeIfAbsent(player.getUUID(), id -> new Selection());
    }

    private static void clearConnector(Selection s) {
        s.connA = null;
        s.connB = null;
        s.pending = null;
    }

    /** Область принадлежит этому модулю: показываем его стыки. */
    public static void setTarget(ServerPlayer player, String name) {
        Selection s = selectionFor(player);
        s.target = name;
        clearConnector(s);
    }

    /** Выделить область целиком (используется командой edit). */
    public static void selectArea(ServerPlayer player, BlockPos p1, BlockPos p2, String name) {
        Selection s = selectionFor(player);
        s.pos1 = p1;
        s.pos2 = p2;
        s.target = name;
        clearConnector(s);
    }

    // ---------- Выдача жезлов ----------

    private static int give(CommandContext<CommandSourceStack> ctx, Item item, String name, String message)
        throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        ItemStack stack = new ItemStack(item);
        stack.set(DataComponents.CUSTOM_NAME, Component.literal(name));
        player.getInventory().add(stack);
        ctx.getSource().sendSuccess(() -> Component.literal(message), false);
        return 1;
    }

    public static int giveWand(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        return give(ctx, Items.BLAZE_ROD, "Жезл модулей",
            "Жезл выдан. ЛКМ по блоку = первый угол, ПКМ по блоку = второй, потом /liminal save имя");
    }

    public static int giveConnectorWand(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        return give(ctx, Items.BREEZE_ROD, "Палка стыков",
            "Палка выдана. Отметь ЛКМ и ПКМ два угла стыка на внешней грани области модуля");
    }

    // ---------- События ----------

    public static void register() {
        AttackBlockCallback.EVENT.register((player, level, hand, pos, direction) -> {
            if (hand != InteractionHand.MAIN_HAND) {
                return InteractionResult.PASS;
            }
            boolean area = player.getMainHandItem().is(Items.BLAZE_ROD);
            boolean connector = player.getMainHandItem().is(Items.BREEZE_ROD);
            if (!area && !connector) {
                return InteractionResult.PASS;
            }
            if (!level.isClientSide() && player instanceof ServerPlayer serverPlayer) {
                if (area) {
                    setCorner(serverPlayer, pos, true);
                } else {
                    // Угол стыка = блок рядом с тем, по чему кликнули (воздух внутри проёма)
                    setConnectorCorner(serverPlayer, pos.relative(direction), true);
                }
            }
            return InteractionResult.SUCCESS;
        });

        UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            if (hand != InteractionHand.MAIN_HAND) {
                return InteractionResult.PASS;
            }
            boolean area = player.getMainHandItem().is(Items.BLAZE_ROD);
            boolean connector = player.getMainHandItem().is(Items.BREEZE_ROD);
            if (!area && !connector) {
                return InteractionResult.PASS;
            }
            if (!level.isClientSide() && player instanceof ServerPlayer serverPlayer) {
                if (area) {
                    setCorner(serverPlayer, hit.getBlockPos(), false);
                } else {
                    setConnectorCorner(serverPlayer, hit.getBlockPos().relative(hit.getDirection()), false);
                }
            }
            return InteractionResult.SUCCESS;
        });

        // Раз в 8 тиков рисуем рамку тем, у кого в руке один из жезлов
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (server.getTickCount() % 8 != 0) {
                return;
            }
            for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                if (player.getMainHandItem().is(Items.BLAZE_ROD) || player.getMainHandItem().is(Items.BREEZE_ROD)) {
                    draw(player);
                }
            }
        });
    }
    // ---------- Углы области ----------

    private static void setCorner(ServerPlayer player, BlockPos pos, boolean first) {
        Selection s = selectionFor(player);
        if (first) {
            s.pos1 = pos.immutable();
        } else {
            s.pos2 = pos.immutable();
        }
        // Новая область: старые стыки и подсветку убираем
        s.target = null;
        clearConnector(s);

        String text = (first ? "Первый" : "Второй") + " угол: " + pos.getX() + " " + pos.getY() + " " + pos.getZ();
        if (s.pos1 != null && s.pos2 != null) {
            BoundingBox box = BoundingBox.fromCorners(s.pos1, s.pos2);
            text += " | область " + box.getXSpan() + "x" + box.getYSpan() + "x" + box.getZSpan()
                    + (box.getXSpan() == box.getZSpan() ? " (квадрат, подходит для генератора)" : " (не квадрат в плане)");
        }
        player.displayClientMessage(Component.literal(text), true);
    }

    // ---------- Углы стыка ----------

    private static void setConnectorCorner(ServerPlayer player, BlockPos pos, boolean first) {
        Selection s = selectionFor(player);
        if (s.target == null || s.pos1 == null || s.pos2 == null) {
            player.displayClientMessage(Component.literal(
                    "Сначала сохрани модуль (/liminal save имя) или открой сохранённый (/liminal edit имя)"), true);
            return;
        }
        if (first) {
            s.connA = pos.immutable();
        } else {
            s.connB = pos.immutable();
        }
        s.pending = null;

        if (s.connA == null || s.connB == null) {
            player.displayClientMessage(Component.literal(
                    (first ? "Первый" : "Второй") + " угол стыка отмечен, отметь " + (first ? "второй (ПКМ)" : "первый (ЛКМ)")), true);
            return;
        }

        String error = computePending(s);
        if (error != null) {
            player.displayClientMessage(Component.literal(error), true);
            return;
        }
        player.displayClientMessage(LiminalCommands.pendingPanel(s.pending), false);
    }

    private static void setCorner(ServerPlayer serverPlayer, BlockPos pos, boolean b) {
    }

    // ---------- Углы области ----------

    // Превращает два угла в прямоугольник на грани области; возвращает текст ошибки или null.
    // Углы могут лежать в крайнем слое блоков области или в слое вплотную снаружи неё.
    private static String computePending(Selection s) {
        BoundingBox box = BoundingBox.fromCorners(s.pos1, s.pos2);
        BlockPos a = s.connA;
        BlockPos b = s.connB;

        int minX = Math.min(a.getX(), b.getX());
        int maxX = Math.max(a.getX(), b.getX());
        int minY = Math.min(a.getY(), b.getY());
        int maxY = Math.max(a.getY(), b.getY());
        int minZ = Math.min(a.getZ(), b.getZ());
        int maxZ = Math.max(a.getZ(), b.getZ());

        // Грань определяем по плоскости, на которой лежат оба угла
        int face;
        if (minZ == maxZ && (minZ == box.minZ() || minZ == box.minZ() - 1)) {
            face = 0;
        } else if (minX == maxX && (minX == box.maxX() || minX == box.maxX() + 1)) {
            face = 1;
        } else if (minZ == maxZ && (minZ == box.maxZ() || minZ == box.maxZ() + 1)) {
            face = 2;
        } else if (minX == maxX && (minX == box.minX() || minX == box.minX() - 1)) {
            face = 3;
        } else {
            return "Оба угла стыка должны лежать на одной грани: в крайнем слое блоков области или вплотную снаружи";
        }

        // Вдоль грани стык не должен выходить за область
        boolean alongX = face == 0 || face == 2;
        int lo = alongX ? minX : minZ;
        int hi = alongX ? maxX : maxZ;
        int boxLo = alongX ? box.minX() : box.minZ();
        int boxHi = alongX ? box.maxX() : box.maxZ();
        if (lo < boxLo || hi > boxHi || minY < box.minY() || maxY > box.maxY()) {
            return "Стык выходит за пределы грани области";
        }

        int u;
        int w;
        switch (face) {
            case 0 -> {
                u = minX - box.minX();
                w = maxX - minX + 1;
            }
            case 1 -> {
                u = minZ - box.minZ();
                w = maxZ - minZ + 1;
            }
            case 2 -> {
                u = box.maxX() - maxX;
                w = maxX - minX + 1;
            }
            default -> {
                u = box.maxZ() - maxZ;
                w = maxZ - minZ + 1;
            }
        }
        int v = minY - box.minY();
        int h = maxY - minY + 1;

        s.pending = new Connector(face, u, v, w, h, w + "x" + h);
        return null;
    }

    // ---------- Отрисовка частицами ----------

    private static void draw(ServerPlayer player) {
        Selection s = SELECTIONS.get(player.getUUID());
        if (s == null || (s.pos1 == null && s.pos2 == null)) {
            return;
        }
        ServerLevel level = (ServerLevel) player.level();
        BlockPos a = s.pos1 != null ? s.pos1 : s.pos2;
        BlockPos b = s.pos2 != null ? s.pos2 : s.pos1;
        BoundingBox box = BoundingBox.fromCorners(a, b);

        double x1 = box.minX();
        double y1 = box.minY();
        double z1 = box.minZ();
        double x2 = box.maxX() + 1.0;
        double y2 = box.maxY() + 1.0;
        double z2 = box.maxZ() + 1.0;

        // Рамка: 12 рёбер
        DustParticleOptions edge = new DustParticleOptions(0xFFD700, 0.8f);
        for (double y : new double[]{y1, y2}) {
            for (double z : new double[]{z1, z2}) {
                line(level, edge, x1, y, z, x2, y, z);
            }
        }
        for (double y : new double[]{y1, y2}) {
            for (double x : new double[]{x1, x2}) {
                line(level, edge, x, y, z1, x, y, z2);
            }
        }
        for (double x : new double[]{x1, x2}) {
            for (double z : new double[]{z1, z2}) {
                line(level, edge, x, y1, z, x, y2, z);
            }
        }

        // Стыки модуля, каждый цветом своего ID
        if (s.target != null) {
            List<Connector> connectors = LiminalCommands.connectorsOf(s.target);
            if (connectors != null) {
                for (Connector c : connectors) {
                    drawConnector(level, box, c, new DustParticleOptions(colorFor(c.id), 1.2f));
                }
            }
        }

        // Новый стык, ожидающий ID, белым; одиночные отмеченные углы маркерами
        DustParticleOptions white = new DustParticleOptions(0xFFFFFF, 1.5f);
        if (s.pending != null) {
            drawConnector(level, box, s.pending, white);
        }
        for (BlockPos corner : new BlockPos[]{s.connA, s.connB}) {
            if (corner != null) {
                level.sendParticles(white, corner.getX() + 0.5, corner.getY() + 0.5, corner.getZ() + 0.5, 1, 0, 0, 0, 0);
            }
        }
    }

    // Прямоугольник стыка на внешней плоскости области
    private static void drawConnector(ServerLevel level, BoundingBox box, Connector c, DustParticleOptions dust) {
        double y1 = box.minY() + c.v;
        double y2 = y1 + c.h;
        double x1;
        double x2;
        double z1;
        double z2;
        switch (c.face) {
            case 0 -> { // север
                x1 = box.minX() + c.u;
                x2 = x1 + c.w;
                z1 = box.minZ();
                z2 = z1;
            }
            case 1 -> { // восток
                x1 = box.maxX() + 1.0;
                x2 = x1;
                z1 = box.minZ() + c.u;
                z2 = z1 + c.w;
            }
            case 2 -> { // юг: сдвиг считается от восточного края
                x2 = box.maxX() + 1.0 - c.u;
                x1 = x2 - c.w;
                z1 = box.maxZ() + 1.0;
                z2 = z1;
            }
            case 3 -> { // запад: сдвиг считается от южного края
                x1 = box.minX();
                x2 = x1;
                z2 = box.maxZ() + 1.0 - c.u;
                z1 = z2 - c.w;
            }
            default -> {
                return;
            }
        }
        grid(level, dust, x1, y1, z1, x2, y2, z2);
    }

    private static void line(ServerLevel level, DustParticleOptions dust,
                             double ax, double ay, double az, double bx, double by, double bz) {
        double length = Math.max(Math.abs(bx - ax), Math.max(Math.abs(by - ay), Math.abs(bz - az)));
        int n = (int) Math.max(1, Math.min(32, Math.round(length)));
        for (int i = 0; i <= n; i++) {
            double t = (double) i / n;
            level.sendParticles(dust, ax + (bx - ax) * t, ay + (by - ay) * t, az + (bz - az) * t,
                1, 0, 0, 0, 0);
        }
    }

    // По одной частице на блок вертикальной плоскости между двумя противоположными углами
    private static void grid(ServerLevel level, DustParticleOptions dust,
                             double ax, double ay, double az, double bx, double by, double bz) {
        double width = Math.max(Math.abs(bx - ax), Math.abs(bz - az));
        double height = by - ay;
        int cols = (int) Math.max(1, Math.min(16, Math.round(width)));
        int rows = (int) Math.max(1, Math.min(16, Math.round(height)));
        for (int c = 0; c < cols; c++) {
            double t = (c + 0.5) / cols;
            for (int r = 0; r < rows; r++) {
                double u = (r + 0.5) / rows;
                level.sendParticles(dust,
                    ax + (bx - ax) * t, ay + height * u, az + (bz - az) * t,
                    1, 0, 0, 0, 0);
            }
        }
    }
}