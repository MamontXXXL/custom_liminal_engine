package com.liminal.engine;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.FlatLevelSource;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.minecraft.world.level.levelgen.flat.FlatLevelGeneratorSettings;

import java.util.concurrent.CompletableFuture;

/** Пустой плоский мир, поверх которого рисуются модули уровня. Выполняется в рабочих потоках. */
public class LiminalGenerator extends FlatLevelSource {

    public static final MapCodec<LiminalGenerator> CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
        FlatLevelGeneratorSettings.CODEC.fieldOf("settings").forGetter(LiminalGenerator::settings),
        Codec.STRING.fieldOf("slot").forGetter(LiminalGenerator::slot)
    ).apply(instance, LiminalGenerator::new));

    private final String slot;

    public LiminalGenerator(FlatLevelGeneratorSettings settings, String slot) {
        super(settings);
        this.slot = slot;
    }

    public String slot() {
        return slot;
    }

    @Override
    protected MapCodec<? extends ChunkGenerator> codec() {
        return CODEC;
    }

    @Override
    public CompletableFuture<ChunkAccess> fillFromNoise(Blender blender, RandomState randomState,
                                                        StructureManager structureManager, ChunkAccess chunk) {
        return super.fillFromNoise(blender, randomState, structureManager, chunk).thenApply(filled -> {
            try {
                LevelManager.forSlot(slot).fillChunk(filled);
            } catch (Exception e) {
                CustomLiminalEngine.LOGGER.error("Ошибка генерации чанка уровня {}", slot, e);
            }
            return filled;
        });
    }
}