package com.liminal.engine;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Переносит игроков, вставших в блок-портал, на уровень, указанный в блоке. */
public final class Portals {
    private static final int COOLDOWN_TICKS = 40;
    private static final Map<UUID, Long> COOLDOWN = new HashMap<>();

    private Portals() {
    }

    public static void register() {
        ServerTickEvents.END_SERVER_TICK.register(Portals::tick);
    }

    private static void tick(MinecraftServer server) {
        long now = server.getTickCount();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (COOLDOWN.getOrDefault(player.getUUID(), 0L) > now) {
                continue;
            }
            BlockPos feet = player.blockPosition();
            Block block = player.level().getBlockState(feet).getBlock();
            if (!(block instanceof LiminalPortalBlock)) {
                block = player.level().getBlockState(feet.above()).getBlock();
            }
            if (block instanceof LiminalPortalBlock portal) {
                COOLDOWN.put(player.getUUID(), now + COOLDOWN_TICKS);
                teleport(server, player, portal.target());
            }
        }
    }

    private static void teleport(MinecraftServer server, ServerPlayer player, String target) {
        String slot;
        String dimension;
        if (target.matches("level_[1-4]")) {
            slot = target;
            dimension = CustomLiminalEngine.MOD_ID + ":" + target;
        } else {
            PackLevels.Entry level = PackLevels.byPack(target);
            if (level == null) {
                player.sendSystemMessage(Component.literal("[Liminal] Портал ведёт на '" + target + "', такого уровня нет"));
                return;
            }
            slot = level.slot();
            dimension = level.dimension();
        }
        Identifier id = Identifier.tryParse(dimension);
        ServerLevel level = id == null ? null : server.getLevel(ResourceKey.create(Registries.DIMENSION, id));
        if (level == null) {
            player.sendSystemMessage(Component.literal("[Liminal] Уровня " + dimension + " нет в этом мире (пак должен быть включён при создании мира)"));
            return;
        }
        BlockPos spawn;
        try {
            spawn = LevelManager.forSlot(slot).spawnPos();
        } catch (IOException e) {
            player.sendSystemMessage(Component.literal("[Liminal] Не удалось подготовить уровень: " + e.getMessage()));
            return;
        }
        // Заранее генерируем чанки вокруг точки появления, чтобы игрок не упал в пустоту
        int cx = spawn.getX() >> 4;
        int cz = spawn.getZ() >> 4;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                level.getChunk(cx + dx, cz + dz);
            }
        }
        player.teleport(new TeleportTransition(level,
            new Vec3(spawn.getX() + 0.5, spawn.getY(), spawn.getZ() + 0.5),
            Vec3.ZERO, player.getYRot(), player.getXRot(), TeleportTransition.DO_NOTHING));
    }
}
