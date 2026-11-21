package com.liminal.engine;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * Превращает файл Litematica (.litematic) в обычную ванильную структуру (.nbt),
 * которую дальше читает наш же код. Блок-сущности (содержимое сундуков) и мобы не переносятся.
 */
public class LitematicImporter {

    // Защита от случайного импорта гигантской схемы
    private static final long MAX_VOLUME = 1_000_000L;

    public record Result(CompoundTag structure, int sizeX, int sizeY, int sizeZ, int fileDataVersion, int currentDataVersion) {}

    public static Result read(Path file) throws IOException {
        CompoundTag root = NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap());
        CompoundTag regions = root.getCompoundOrEmpty("Regions");
        if (regions.isEmpty()) {
            throw new IOException("В файле нет регионов, это точно .litematic?");
        }

        // Общая палитра для всех регионов и список блоков {x, y, z, индекс палитры} в общих координатах
        List<CompoundTag> palette = new ArrayList<>();
        Map<String, Integer> paletteIndex = new HashMap<>();
        List<int[]> blocks = new ArrayList<>();

        int minX = Integer.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxY = Integer.MIN_VALUE;
        int maxZ = Integer.MIN_VALUE;
        long volume = 0;

        for (String regionName : regions.keySet()) {
            CompoundTag region = regions.getCompoundOrEmpty(regionName);
            CompoundTag size = region.getCompoundOrEmpty("Size");
            CompoundTag position = region.getCompoundOrEmpty("Position");
            int sx = size.getIntOr("x", 0);
            int sy = size.getIntOr("y", 0);
            int sz = size.getIntOr("z", 0);
            int w = Math.abs(sx);
            int h = Math.abs(sy);
            int l = Math.abs(sz);
            if (w == 0 || h == 0 || l == 0) {
                continue;
            }

            volume += (long) w * h * l;
            if (volume > MAX_VOLUME) {
                throw new IOException("Постройка слишком большая (больше " + MAX_VOLUME + " блоков)");
            }

            // Отрицательный размер означает, что регион растёт от Position в минус
            int rx = position.getIntOr("x", 0) + (sx < 0 ? sx + 1 : 0);
            int ry = position.getIntOr("y", 0) + (sy < 0 ? sy + 1 : 0);
            int rz = position.getIntOr("z", 0) + (sz < 0 ? sz + 1 : 0);
            minX = Math.min(minX, rx);
            minY = Math.min(minY, ry);
            minZ = Math.min(minZ, rz);
            maxX = Math.max(maxX, rx + w - 1);
            maxY = Math.max(maxY, ry + h - 1);
            maxZ = Math.max(maxZ, rz + l - 1);

            // Палитра региона -> общая палитра
            ListTag regionPalette = region.getListOrEmpty("BlockStatePalette");
            if (regionPalette.isEmpty()) {
                continue;
            }
            int[] map = new int[regionPalette.size()];
            for (int i = 0; i < regionPalette.size(); i++) {
                CompoundTag entry = regionPalette.getCompoundOrEmpty(i);
                String key = paletteKey(entry);
                Integer index = paletteIndex.get(key);
                if (index == null) {
                    index = palette.size();
                    palette.add(cleanEntry(entry));
                    paletteIndex.put(key, index);
                }
                map[i] = index;
            }

            // Блоки хранятся упакованными в long[] (значения могут переходить через границу long)
            long[] states = region.getLongArray("BlockStates").orElse(new long[0]);
            int bits = Math.max(2, 32 - Integer.numberOfLeadingZeros(regionPalette.size() - 1));
            long mask = (1L << bits) - 1;
            for (int y = 0; y < h; y++) {
                for (int z = 0; z < l; z++) {
                    for (int x = 0; x < w; x++) {
                        long index = ((long) y * l + z) * w + x;
                        int value = readPacked(states, index, bits, mask);
                        if (value >= map.length) {
                            value = 0;
                        }
                        blocks.add(new int[]{rx + x, ry + y, rz + z, map[value]});
                    }
                }
            }
        }

        if (blocks.isEmpty()) {
            throw new IOException("В файле нет блоков");
        }

        int sizeX = maxX - minX + 1;
        int sizeY = maxY - minY + 1;
        int sizeZ = maxZ - minZ + 1;

        // Версию данных берём у пустой ванильной структуры: так она точно совпадёт с текущей игрой
        int currentVersion = new StructureTemplate().save(new CompoundTag()).getIntOr("DataVersion", 0);

        CompoundTag out = new CompoundTag();
        out.putInt("DataVersion", currentVersion);

        ListTag sizeTag = new ListTag();
        sizeTag.add(IntTag.valueOf(sizeX));
        sizeTag.add(IntTag.valueOf(sizeY));
        sizeTag.add(IntTag.valueOf(sizeZ));
        out.put("size", sizeTag);

        ListTag paletteTag = new ListTag();
        for (CompoundTag entry : palette) {
            paletteTag.add(entry);
        }
        out.put("palette", paletteTag);

        ListTag blocksTag = new ListTag();
        for (int[] b : blocks) {
            CompoundTag blockTag = new CompoundTag();
            ListTag pos = new ListTag();
            pos.add(IntTag.valueOf(b[0] - minX));
            pos.add(IntTag.valueOf(b[1] - minY));
            pos.add(IntTag.valueOf(b[2] - minZ));
            blockTag.put("pos", pos);
            blockTag.putInt("state", b[3]);
            blocksTag.add(blockTag);
        }
        out.put("blocks", blocksTag);
        out.put("entities", new ListTag());

        return new Result(out, sizeX, sizeY, sizeZ, root.getIntOr("MinecraftDataVersion", 0), currentVersion);
    }

    // Ключ для сравнения одинаковых состояний блока: имя + отсортированные свойства
    private static String paletteKey(CompoundTag entry) {
        StringBuilder sb = new StringBuilder(entry.getStringOr("Name", "minecraft:air"));
        CompoundTag props = entry.getCompoundOrEmpty("Properties");
        for (String key : new TreeSet<>(props.keySet())) {
            sb.append(',').append(key).append('=').append(props.getStringOr(key, ""));
        }
        return sb.toString();
    }

    // Запись палитры в ванильном формате: Name + Properties
    private static CompoundTag cleanEntry(CompoundTag entry) {
        CompoundTag out = new CompoundTag();
        out.putString("Name", entry.getStringOr("Name", "minecraft:air"));
        CompoundTag props = entry.getCompoundOrEmpty("Properties");
        if (!props.isEmpty()) {
            CompoundTag cleaned = new CompoundTag();
            for (String key : props.keySet()) {
                cleaned.putString(key, props.getStringOr(key, ""));
            }
            out.put("Properties", cleaned);
        }
        return out;
    }

    private static int readPacked(long[] data, long index, int bits, long mask) {
        long start = index * bits;
        int startLong = (int) (start >>> 6);
        int endLong = (int) (((index + 1) * bits - 1) >>> 6);
        int shift = (int) (start & 63);
        if (startLong >= data.length) {
            return 0;
        }
        if (startLong == endLong) {
            return (int) ((data[startLong] >>> shift) & mask);
        }
        if (endLong >= data.length) {
            return 0;
        }
        return (int) (((data[startLong] >>> shift) | (data[endLong] << (64 - shift))) & mask);
    }
}