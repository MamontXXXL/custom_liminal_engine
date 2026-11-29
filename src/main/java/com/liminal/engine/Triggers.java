package com.liminal.engine;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.network.protocol.game.ClientboundSoundEntityPacket;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.block.Block;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Выполняет действия блоков-триггеров, когда игрок входит в блок (один раз за вход).
 * Действия (поле "do"): toggle_music, music_on, music_off, message (чат), actionbar (над хотбаром), play_sound.
 */
public final class Triggers {
    private static final Map<UUID, BlockPos> INSIDE = new HashMap<>();

    private Triggers() {
    }

    public static void register() {
        ServerTickEvents.END_SERVER_TICK.register(Triggers::tick);
    }

    private static void tick(MinecraftServer server) {
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            BlockPos pos = player.blockPosition();
            Block block = player.level().getBlockState(pos).getBlock();
            if (!(block instanceof LiminalTriggerBlock)) {
                pos = pos.above();
                block = player.level().getBlockState(pos).getBlock();
            }
            if (block instanceof LiminalTriggerBlock trigger) {
                BlockPos last = INSIDE.get(player.getUUID());
                if (!pos.equals(last)) {
                    INSIDE.put(player.getUUID(), pos.immutable());
                    for (LiminalTriggerBlock.Action action : trigger.actions()) {
                        run(player, action);
                    }
                }
            } else {
                INSIDE.remove(player.getUUID());
            }
        }
    }

    private static void run(ServerPlayer player, LiminalTriggerBlock.Action action) {
        switch (action.type()) {
            case "toggle_music" -> Music.toggle(player);
            case "music_on" -> Music.set(player, true);
            case "music_off" -> Music.set(player, false);
            case "message" -> player.sendSystemMessage(Component.literal(action.text()));
            case "actionbar" -> player.displayClientMessage(Component.literal(action.text()), true);
            case "play_sound" -> {
                Identifier id = Identifier.tryParse(action.sound());
                if (id != null) {
                    player.connection.send(new ClientboundSoundEntityPacket(
                        Holder.direct(SoundEvent.createVariableRangeEvent(id)), SoundSource.BLOCKS, player,
                        1.0f, 1.0f, player.getRandom().nextLong()));
                }
            }
            default -> CustomLiminalEngine.LOGGER.warn("Триггер: неизвестное действие '{}'", action.type());
        }
    }
}
