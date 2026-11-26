package com.liminal.engine.core;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Random;

/**
 * Собирает прямоугольную сетку из модулей, стыкуя их по коннекторам.
 * Две соседние грани стыкуются, если на них одинаковый набор стыков: тот же размер, то же место
 * (зеркально) и совместимые ID. Грань без стыков = глухая стена, стыкуется только с такой же.
 * Не зависит от Minecraft.
 */
public final class GridGenerator {

    // Слово в правилах: стык с правилом "<id> any <вес>" может смотреть на что угодно
    private static final String ANY = "any";

    public record Piece(String name, List<Connector> connectors, boolean allowRotation, int weight) {}

    /** rotation = число поворотов на 90° по часовой стрелке (0..3). */
    public record Cell(String name, int rotation) {}

    private record Candidate(Piece piece, int rotation, List<List<Connector>> faces) {}

    private record Scored(Candidate candidate, double key) {}

    private final List<Candidate> candidates = new ArrayList<>();
    private final SocketRules rules;
    private final int cellSize;
    private final int width;
    private final int depth;
    private final boolean closedBorders;
    private final Random random;
    private final int maxSteps;
    private final Candidate[] chosen;
    private int steps;

    private GridGenerator(List<Piece> pieces, SocketRules rules, int cellSize, int width, int depth,
                          boolean closedBorders, Random random, int maxSteps) {
        this.rules = rules;
        this.cellSize = cellSize;
        this.width = width;
        this.depth = depth;
        this.closedBorders = closedBorders;
        this.random = random;
        this.maxSteps = maxSteps;
        this.chosen = new Candidate[width * depth];

        for (Piece piece : pieces) {
            if (piece.weight() <= 0) {
                continue;
            }
            int rotations = piece.allowRotation() ? 4 : 1;
            for (int r = 0; r < rotations; r++) {
                // Поворот по часовой на r четвертей: стык с грани f переезжает на грань (f + r) % 4,
                // а его u, v, w, h не меняются
                List<List<Connector>> faces = new ArrayList<>();
                for (int i = 0; i < 4; i++) {
                    faces.add(new ArrayList<>());
                }
                for (Connector c : piece.connectors()) {
                    if (c.face >= 0 && c.face < 4) {
                        faces.get((c.face + r) % 4).add(c);
                    }
                }
                candidates.add(new Candidate(piece, r, faces));
            }
        }
    }

    /**
     * Возвращает сетку [x][z] или null, если за maxSteps шагов собрать не удалось.
     * closedBorders: на краю сетки наружу должны смотреть глухие стены.
     */
    public static Cell[][] generate(List<Piece> pieces, SocketRules rules, int cellSize, int width, int depth,
                                    boolean closedBorders, Random random, int maxSteps) {
        GridGenerator generator = new GridGenerator(pieces, rules, cellSize, width, depth, closedBorders, random, maxSteps);
        if (!generator.fill(0)) {
            return null;
        }
        Cell[][] grid = new Cell[width][depth];
        for (int z = 0; z < depth; z++) {
            for (int x = 0; x < width; x++) {
                Candidate c = generator.chosen[z * width + x];
                grid[x][z] = new Cell(c.piece().name(), c.rotation());
            }
        }
        return grid;
    }

    /**
     * Насколько две смежные грани подходят друг другу: 0 = не стыкуются, иначе вес.
     * Пустые грани (стена к стене) стыкуются с весом 1.
     */
    private double strictFaceWeight(List<Connector> a, List<Connector> b) {
        if (a.size() != b.size()) {
            return 0;
        }
        double weight = 1.0;
        boolean[] used = new boolean[b.size()];
        for (Connector ca : a) {
            int found = -1;
            for (int j = 0; j < b.size(); j++) {
                Connector cb = b.get(j);
                // Противоположные грани зеркальны: сдвиг считается с другой стороны
                if (!used[j] && cb.u == cellSize - ca.u - ca.w && cb.v == ca.v && cb.w == ca.w && cb.h == ca.h) {
                    found = j;
                    break;
                }
            }
            if (found < 0) {
                return 0;
            }
            used[found] = true;
            int link = rules.weight(ca.id, b.get(found).id);
            if (link <= 0) {
                return 0;
            }
            weight *= (double) link / SocketRules.DEFAULT_SELF_WEIGHT;
        }
        return weight;
    }

    // Заполняем ячейки по строкам; сверяемся с западным и северным соседями
    private boolean fill(int index) {
        if (index == chosen.length) {
            return true;
        }
        if (++steps > maxSteps) {
            return false;
        }

        int x = index % width;
        int z = index / width;
        Candidate west = x > 0 ? chosen[index - 1] : null;
        Candidate north = z > 0 ? chosen[index - width] : null;

        List<Scored> options = new ArrayList<>();
        for (Candidate c : candidates) {
            if (closedBorders) {
                if (x == 0 && !c.faces().get(3).isEmpty()) {
                    continue;
                }
                if (x == width - 1 && !c.faces().get(1).isEmpty()) {
                    continue;
                }
                if (z == 0 && !c.faces().get(0).isEmpty()) {
                    continue;
                }
                if (z == depth - 1 && !c.faces().get(2).isEmpty()) {
                    continue;
                }
            }
            double w = c.piece().weight();
            if (west != null) {
                w *= faceWeight(west.faces().get(1), c.faces().get(3));
            }
            if (north != null) {
                w *= faceWeight(north.faces().get(2), c.faces().get(0));
            }
            if (w <= 0) {
                continue;
            }
            // Взвешенный случайный порядок: чем больше вес, тем вероятнее быть в начале списка
            double key = -Math.log(1.0 - random.nextDouble()) / w;
            options.add(new Scored(c, key));
        }
        options.sort(Comparator.comparingDouble(Scored::key));

        for (Scored s : options) {
            chosen[index] = s.candidate();
            if (fill(index + 1)) {
                return true;
            }
            if (steps > maxSteps) {
                return false;
            }
        }
        chosen[index] = null;
        return false;
    }

    /**
     * Вес стыковки двух граней. Сначала строгое совпадение; если его нет, работает правило
     * «открытых» стыков: стык, для которого задано /liminal link <id> any <вес>,
     * может смотреть на стену или на стык другой формы.
     */
    private double faceWeight(List<Connector> a, List<Connector> b) {
        double strict = strictFaceWeight(a, b);
        if (strict > 0) {
            return strict;
        }
        return Math.max(openWeight(a), openWeight(b));
    }

    private double openWeight(List<Connector> face) {
        if (face.isEmpty()) {
            return 0;
        }
        double weight = 1.0;
        for (Connector c : face) {
            int link = rules.weight(c.id, ANY);
            if (link <= 0) {
                return 0;
            }
            weight *= (double) link / SocketRules.DEFAULT_SELF_WEIGHT;
        }
        return weight;
    }
}
