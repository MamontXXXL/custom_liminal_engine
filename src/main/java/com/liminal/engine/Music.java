package com.liminal.engine;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.protocol.game.ClientboundSoundEntityPacket;
import net.minecraft.network.protocol.game.ClientboundStopSoundPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Музыка уровня. Раз в секунду смотрим, на каком уровне игрок: если у уровня (pack.json -> music) есть трек,
 * играем его игроку и перезапускаем по истечении length. Выключается блоком-триггером, только для этого игрока.
 * Всё на сервере: звук идёт обычным пакетом и следует за игроком, останавливается пакетом остановки.
 */
public final class Music {
    private static final class State {
        String sound = "";
        long startedAt;
    }

    private static final Map<UUID, State> STATE = new HashMap<>();
    private static final Set<UUID> MUTED = new HashSet<>();

    private Music() {
    }

    public static void register() {
        ServerTickEvents.END_SERVER_TICK.register(Music::tick);
    }

    /** Включить или выключить музыку игроку (из блока-триггера). Возвращает новое состояние «включена». */
    public static boolean set(ServerPlayer player, boolean enabled) {
        if (enabled) {
            MUTED.remove(player.getUUID());
        } else {
            MUTED.add(player.getUUID());
            stop(player);
        }
        return enabled;
    }

    public static boolean toggle(ServerPlayer player) {
        return set(player, MUTED.contains(player.getUUID()));
    }

    private static void tick(MinecraftServer server) {
        long now = server.getTickCount();
        if (now % 20 != 0) {
            return;
        }
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            PackLevels.Entry entry = levelOf(player);
            boolean wanted = entry != null && entry.music() != null && entry.music().sound != null
                && !entry.music().sound.isBlank() && !MUTED.contains(player.getUUID());
            State state = STATE.get(player.getUUID());
            if (!wanted) {
                if (state != null) {
                    stop(player);
                }
                continue;
            }
            String sound = entry.music().sound;
            int length = entry.music().length;
            if (state != null && !state.sound.equals(sound)) {
                stop(player);
                state = null;
            }
            if (state == null) {
                start(player, sound, entry.music().volume, now);
            } else if (length > 0 && now - state.startedAt >= length * 20L) {
                state.startedAt = now;
                send(player, sound, entry.music().volume);
            }
        }
    }

    private static PackLevels.Entry levelOf(ServerPlayer player) {
        for (PackLevels.Entry entry : PackLevels.all()) {
            Identifier id = Identifier.tryParse(entry.dimension());
            if (id != null && player.level().dimension().equals(ResourceKey.create(Registries.DIMENSION, id))) {
                return entry;
            }
        }
        return null;
    }

    private static void start(ServerPlayer player, String sound, float volume, long now) {
        State state = new State();
        state.sound = sound;
        state.startedAt = now;
        STATE.put(player.getUUID(), state);
        CustomLiminalEngine.LOGGER.info("Музыка: запуск '{}' игроку {}", sound, player.getName().getString());
        send(player, sound, volume);
    }

    private static void send(ServerPlayer player, String sound, float volume) {
        Identifier id = Identifier.tryParse(sound);
        if (id == null) {
            CustomLiminalEngine.LOGGER.warn("Музыка: некорректный id звука '{}'", sound);
            return;
        }
        Holder<SoundEvent> event = Holder.direct(SoundEvent.createVariableRangeEvent(id));
        player.connection.send(new ClientboundSoundEntityPacket(
            event, SoundSource.MUSIC, player, volume, 1.0f, player.getRandom().nextLong()));
    }

    private static void stop(ServerPlayer player) {
        State state = STATE.remove(player.getUUID());
        if (state == null) {
            return;
        }
        CustomLiminalEngine.LOGGER.info("Музыка: остановка '{}' игроку {}", state.sound, player.getName().getString());
        Identifier id = Identifier.tryParse(state.sound);
        if (id != null) {
            player.connection.send(new ClientboundStopSoundPacket(id, SoundSource.MUSIC));
        }
    }
}
