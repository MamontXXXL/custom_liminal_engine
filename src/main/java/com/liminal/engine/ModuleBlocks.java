package com.liminal.engine;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;

import java.io.IOException;
import java.nio.file.Path;

/** Блоки модуля в компактном виде: быстрая запись куска модуля прямо в чанк. */
final class ModuleBlocks {
    private static final Rotation[] ROTATIONS = {
        Rotation.NONE, Rotation.CLOCKWISE_90, Rotation.CLOCKWISE_180, Rotation.COUNTERCLOCKWISE_90
    };
    private static final String ANCHOR_X = "liminal_anchor_x";
    private static final String ANCHOR_Y = "liminal_anchor_y";
    private static final String ANCHOR_Z = "liminal_anchor_z";

    final int sizeX;
    final int sizeY;
    final int sizeZ;
    final int anchorX;
    final int anchorY;
    final int anchorZ;

    private final int count;
    private final int[] bx;
    private final int[] by;
    private final int[] bz;
    private final int[] bs;
    private final BlockState[][] palettes = new BlockState[4][];

    private ModuleBlocks(CompoundTag tag) {
        ListTag size = tag.getListOrEmpty("size");
        sizeX = size.getIntOr(0, 0);
        sizeY = size.getIntOr(1, 0);
        sizeZ = size.getIntOr(2, 0);
        anchorX = tag.getIntOr(ANCHOR_X, 0);
        anchorY = tag.getIntOr(ANCHOR_Y, 0);
        anchorZ = tag.getIntOr(ANCHOR_Z, 0);

        ListTag paletteTag = tag.getListOrEmpty("palette");
        BlockState[] base = new BlockState[Math.max(1, paletteTag.size())];
        base[0] = net.minecraft.world.level.block.Blocks.AIR.defaultBlockState();
        for (int i = 0; i < paletteTag.size(); i++) {
            base[i] = NbtUtils.readBlockState(BuiltInRegistries.BLOCK, paletteTag.getCompoundOrEmpty(i));
        }
        for (int r = 0; r < 4; r++) {
            palettes[r] = new BlockState[base.length];
            for (int i = 0; i < base.length; i++) {
                palettes[r][i] = base[i].rotate(ROTATIONS[r]);
            }
        }

        ListTag blocks = tag.getListOrEmpty("blocks");
        count = blocks.size();
        bx = new int[count];
        by = new int[count];
        bz = new int[count];
        bs = new int[count];
        for (int i = 0; i < count; i++) {
            CompoundTag block = blocks.getCompoundOrEmpty(i);
            ListTag pos = block.getListOrEmpty("pos");
            bx[i] = pos.getIntOr(0, 0);
            by[i] = pos.getIntOr(1, 0);
            bz[i] = pos.getIntOr(2, 0);
            bs[i] = Math.max(0, Math.min(base.length - 1, block.getIntOr("state", 0)));
        }
    }

    static ModuleBlocks load(Path file) throws IOException {
        return new ModuleBlocks(NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap()));
    }

    /**
     * Записывает в чанк ту часть модуля, которая в него попадает.
     * rot: число поворотов на 90° по часовой; (ox, oy, oz): мировой минимальный угол повёрнутой коробки модуля.
     */
    void write(ChunkAccess chunk, int chunkMinX, int chunkMinZ, int rot, int ox, int oy, int oz,
               BlockPos.MutableBlockPos pos) {
        BlockState[] palette = palettes[rot];
        for (int i = 0; i < count; i++) {
            int x;
            int z;
            switch (rot) {
                case 1 -> {
                    x = sizeZ - 1 - bz[i];
                    z = bx[i];
                }
                case 2 -> {
                    x = sizeX - 1 - bx[i];
                    z = sizeZ - 1 - bz[i];
                }
                case 3 -> {
                    x = bz[i];
                    z = sizeX - 1 - bx[i];
                }
                default -> {
                    x = bx[i];
                    z = bz[i];
                }
            }
            int wx = ox + x;
            int wz = oz + z;
            int lx = wx - chunkMinX;
            int lz = wz - chunkMinZ;
            if (lx < 0 || lx > 15 || lz < 0 || lz > 15) {
                continue;
            }
            int wy = oy + by[i];
            if (wy < LevelManager.MIN_Y || wy > LevelManager.MAX_Y) {
                continue;
            }
            chunk.setBlockState(pos.set(wx, wy, wz), palette[bs[i]], 0);
        }
    }
}