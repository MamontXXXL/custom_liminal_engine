package com.liminal.engine.core;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/**
 * Свободный рост: модули любых размеров цепляются друг к другу по стыкам, без сетки.
 * Координаты целочисленные, x на восток, z на юг, y вверх; старт в (0, 0, 0).
 * Не зависит от Minecraft.
 */
public final class GrowthGenerator {

    // Слово в правилах: стык с правилом "<id> any <вес>" может смотреть на стену или на стык другой формы
    private static final String ANY = "any";

    public record Piece(String name, int sizeX, int sizeY, int sizeZ, List<Connector> connectors,
                        boolean allowRotation, int weight) {}

    /** Поставленный модуль: минимальный угол повёрнутой коробки (x, y, z) и её размеры. */
    public record Placement(String name, int rotation, int x, int y, int z, int dx, int dy, int dz) {}

    public record Result(List<Placement> placements, int deadEnds) {}

    // Модуль в одном из поворотов: размеры и стыки уже в мировых гранях
    private record Oriented(Piece piece, int rotation, int dx, int dy, int dz,
                            List<Connector> connectors, double share) {}

    // Стык в мировых координатах: плоскость, отрезок вдоль неё, отрезок по высоте
    private record Wc(int face, int plane, int lo, int hi, int yLo, int yHi, String id) {}

    private static final class Placed {
        final Oriented o;
        final int x;
        final int y;
        final int z;
        final List<Wc> conns = new ArrayList<>();

        Placed(Oriented o, int x, int y, int z) {
            this.o = o;
            this.x = x;
            this.y = y;
            this.z = z;
            for (Connector c : o.connectors()) {
                int plane;
                int lo;
                int hi;
                switch (c.face) {
                    case 0 -> { // север
                        plane = z;
                        lo = x + c.u;
                        hi = lo + c.w;
                    }
                    case 1 -> { // восток
                        plane = x + o.dx();
                        lo = z + c.u;
                        hi = lo + c.w;
                    }
                    case 2 -> { // юг: сдвиг от восточного края
                        plane = z + o.dz();
                        hi = x + o.dx() - c.u;
                        lo = hi - c.w;
                    }
                    default -> { // запад: сдвиг от южного края
                        plane = x;
                        hi = z + o.dz() - c.u;
                        lo = hi - c.w;
                    }
                }
                conns.add(new Wc(c.face, plane, lo, hi, y + c.v, y + c.v + c.h, c.id));
            }
        }

        int dx() {
            return o.dx();
        }

        int dy() {
            return o.dy();
        }

        int dz() {
            return o.dz();
        }
    }

    private record Open(Placed owner, Wc wc) {}

    private final SocketRules rules;
    private Random random;
    private final List<Oriented> all = new ArrayList<>();

    private GrowthGenerator(List<Piece> pieces, SocketRules rules, Random random) {
        this.rules = rules;
        this.random = random;
        for (Piece piece : pieces) {
            if (piece.weight() > 0 && piece.sizeX() > 0 && piece.sizeZ() > 0) {
                all.addAll(orientations(piece));
            }
        }
    }

    /**
     * Растит структуру из count модулей. startName может быть null (тогда старт выбирается случайно).
     * Возвращает null, если нет модуля, с которого можно начать (нужен хотя бы один стык).
     */
    public static Result grow(List<Piece> pieces, SocketRules rules, String startName, int count, Random random) {
        return new GrowthGenerator(pieces, rules, random).run(startName, count);
    }

    // ---------- Повороты ----------

    private static List<Oriented> orientations(Piece piece) {
        List<Oriented> raw = new ArrayList<>();
        int rotations = piece.allowRotation() ? 4 : 1;
        for (int r = 0; r < rotations; r++) {
            boolean swap = r % 2 == 1;
            int dx = swap ? piece.sizeZ() : piece.sizeX();
            int dz = swap ? piece.sizeX() : piece.sizeZ();
            // Поворот по часовой на r четвертей: стык с грани f переезжает на грань (f + r) % 4,
            // его u, v, w, h не меняются
            List<Connector> rotated = new ArrayList<>();
            for (Connector c : piece.connectors()) {
                if (c.face >= 0 && c.face < 4) {
                    rotated.add(new Connector((c.face + r) % 4, c.u, c.v, c.w, c.h, c.id));
                }
            }
            raw.add(new Oriented(piece, r, dx, piece.sizeY(), dz, rotated, 1.0));
        }

        // Повороты, неотличимые для стыковки, делят вес между собой
        List<Oriented> result = new ArrayList<>();
        for (Oriented o : raw) {
            String sig = signature(o);
            int same = 0;
            for (Oriented other : raw) {
                if (signature(other).equals(sig)) {
                    same++;
                }
            }
            result.add(new Oriented(o.piece(), o.rotation(), o.dx(), o.dy(), o.dz(), o.connectors(), 1.0 / same));
        }
        return result;
    }

    private static String signature(Oriented o) {
        List<String> parts = new ArrayList<>();
        for (Connector c : o.connectors()) {
            parts.add(c.face + "," + c.u + "," + c.v + "," + c.w + "," + c.h + "," + c.id);
        }
        Collections.sort(parts);
        return o.dx() + "x" + o.dz() + ":" + String.join(";", parts);
    }

    // ---------- Рост ----------

    private Result run(String startName, int count) {
        List<Oriented> starts = new ArrayList<>();
        for (Oriented o : all) {
            if (o.rotation() != 0 || o.connectors().isEmpty()) {
                continue;
            }
            if (startName != null && !o.piece().name().equals(startName)) {
                continue;
            }
            starts.add(o);
        }
        if (starts.isEmpty()) {
            return null;
        }

        double total = 0;
        for (Oriented o : starts) {
            total += o.piece().weight();
        }
        double pick = random.nextDouble() * total;
        Oriented start = starts.get(starts.size() - 1);
        for (Oriented o : starts) {
            pick -= o.piece().weight();
            if (pick <= 0) {
                start = o;
                break;
            }
        }

        List<Placed> placed = new ArrayList<>();
        List<Open> frontier = new ArrayList<>();
        Placed first = new Placed(start, 0, 0, 0);
        placed.add(first);
        for (Wc wc : first.conns) {
            frontier.add(new Open(first, wc));
        }

        int deadEnds = 0;
        while (placed.size() < count && !frontier.isEmpty()) {
            int index = random.nextInt(frontier.size());
            Open open = frontier.get(index);
            frontier.set(index, frontier.get(frontier.size() - 1));
            frontier.remove(frontier.size() - 1);

            // Уже занят: к этому стыку пристыковался другой модуль
            if (hasPartner(open.wc(), open.owner(), placed)) {
                continue;
            }

            Placed next = chooseNext(open, placed);
            if (next == null) {
                deadEnds++;
                continue;
            }
            placed.add(next);
            for (Wc wc : next.conns) {
                if (!hasPartner(wc, next, placed)) {
                    frontier.add(new Open(next, wc));
                }
            }
        }

        List<Placement> out = new ArrayList<>();
        for (Placed p : placed) {
            out.add(new Placement(p.o.piece().name(), p.o.rotation(), p.x, p.y, p.z, p.dx(), p.dy(), p.dz()));
        }
        return new Result(out, deadEnds);
    }

    // Подбирает модуль, который можно пристыковать к свободному стыку; null, если ничего не подходит
    private Placed chooseNext(Open open, List<Placed> placed) {
        Wc a = open.wc();
        int needFace = (a.face() + 2) % 4;
        int w = a.hi() - a.lo();
        int h = a.yHi() - a.yLo();

        List<Placed> options = new ArrayList<>();
        List<Double> weights = new ArrayList<>();
        double total = 0;

        for (Oriented o : all) {
            for (Connector c : o.connectors()) {
                if (c.face != needFace || c.w != w || c.h != h) {
                    continue;
                }
                // Кладём так, чтобы стык нового модуля совпал со свободным стыком
                int y = a.yLo() - c.v;
                int x;
                int z;
                switch (needFace) {
                    case 0 -> {
                        z = a.plane();
                        x = a.lo() - c.u;
                    }
                    case 1 -> {
                        x = a.plane() - o.dx();
                        z = a.lo() - c.u;
                    }
                    case 2 -> {
                        z = a.plane() - o.dz();
                        x = a.lo() - o.dx() + c.u + c.w;
                    }
                    default -> {
                        x = a.plane();
                        z = a.lo() - o.dz() + c.u + c.w;
                    }
                }
                Placed candidate = new Placed(o, x, y, z);
                double weight = contacts(candidate, placed);
                if (weight <= 0) {
                    continue;
                }
                weight *= o.piece().weight() * o.share();
                options.add(candidate);
                weights.add(weight);
                total += weight;
            }
        }
        if (options.isEmpty()) {
            return null;
        }
        double pick = random.nextDouble() * total;
        for (int i = 0; i < options.size(); i++) {
            pick -= weights.get(i);
            if (pick <= 0) {
                return options.get(i);
            }
        }
        return options.get(options.size() - 1);
    }

    // Есть ли у стыка пара: стык другого модуля ровно напротив (то же место, зеркальная грань)
    private static boolean hasPartner(Wc wc, Placed self, List<Placed> placed) {
        int partnerFace = (wc.face() + 2) % 4;
        for (Placed m : placed) {
            if (m == self) {
                continue;
            }
            for (Wc other : m.conns) {
                if (other.face() == partnerFace && other.plane() == wc.plane()
                    && other.lo() == wc.lo() && other.hi() == wc.hi()
                    && other.yLo() == wc.yLo() && other.yHi() == wc.yHi()) {
                    return true;
                }
            }
        }
        return false;
    }

    // ---------- Проверка, что новый модуль ничего не ломает ----------

    private static boolean overlaps(Placed a, Placed b) {
        return a.x < b.x + b.dx() && b.x < a.x + a.dx()
            && a.y < b.y + b.dy() && b.y < a.y + a.dy()
            && a.z < b.z + b.dz() && b.z < a.z + a.dz();
    }

    private static int plane(Placed p, int face) {
        return switch (face) {
            case 0 -> p.z;
            case 1 -> p.x + p.dx();
            case 2 -> p.z + p.dz();
            default -> p.x;
        };
    }

    private static int alongLo(Placed p, int face) {
        return face % 2 == 0 ? p.x : p.z;
    }

    private static int alongHi(Placed p, int face) {
        return face % 2 == 0 ? p.x + p.dx() : p.z + p.dz();
    }

    private static List<Wc> inside(List<Wc> list, int face, int lo, int hi, int yLo, int yHi) {
        List<Wc> result = new ArrayList<>();
        for (Wc c : list) {
            if (c.face() == face
                && Math.max(lo, c.lo()) < Math.min(hi, c.hi())
                && Math.max(yLo, c.yLo()) < Math.min(yHi, c.yHi())) {
                result.add(c);
            }
        }
        return result;
    }

    /**
     * 0, если модуль пересекается с уже стоящими или на каком-то месте касания стыки не сходятся
     * (то есть он перекрыл бы чужой стык). Иначе положительный вес.
     */
    private double contacts(Placed b, List<Placed> placed) {
        if (!finalized.isEmpty() && touchesFinalized(b)) {
            return 0;
        }
        for (Placed m : placed) {
            if (overlaps(m, b)) {
                return 0;
            }
        }
        double total = 1.0;
        for (Placed m : placed) {
            for (int g = 0; g < 4; g++) {
                int mf = (g + 2) % 4;
                if (plane(b, g) != plane(m, mf)) {
                    continue;
                }
                int lo = Math.max(alongLo(b, g), alongLo(m, mf));
                int hi = Math.min(alongHi(b, g), alongHi(m, mf));
                int yLo = Math.max(b.y, m.y);
                int yHi = Math.min(b.y + b.dy(), m.y + m.dy());
                if (hi <= lo || yHi <= yLo) {
                    continue; // только касаются по ребру или углу
                }
                List<Wc> listB = inside(b.conns, g, lo, hi, yLo, yHi);
                List<Wc> listM = inside(m.conns, mf, lo, hi, yLo, yHi);
                double w = contactWeight(listB, listM);
                if (w <= 0) {
                    return 0;
                }
                total *= w;
            }
        }
        return total;
    }

    private double contactWeight(List<Wc> a, List<Wc> b) {
        double strict = strictPair(a, b);
        if (strict > 0) {
            return strict;
        }
        return Math.max(openWeight(a), openWeight(b));
    }

    // Строго: те же стыки в тех же местах и совместимые ID (стена к стене тоже подходит)
    private double strictPair(List<Wc> a, List<Wc> b) {
        if (a.size() != b.size()) {
            return 0;
        }
        double weight = 1.0;
        boolean[] used = new boolean[b.size()];
        for (Wc ca : a) {
            int found = -1;
            for (int j = 0; j < b.size(); j++) {
                Wc cb = b.get(j);
                if (!used[j] && ca.lo() == cb.lo() && ca.hi() == cb.hi()
                    && ca.yLo() == cb.yLo() && ca.yHi() == cb.yHi()) {
                    found = j;
                    break;
                }
            }
            if (found < 0) {
                return 0;
            }
            used[found] = true;
            int link = rules.weight(ca.id(), b.get(found).id());
            if (link <= 0) {
                return 0;
            }
            weight *= (double) link / SocketRules.DEFAULT_SELF_WEIGHT;
        }
        return weight;
    }

    // Правило "<id> any <вес>": такой стык может смотреть на что угодно
    private double openWeight(List<Wc> list) {
        if (list.isEmpty()) {
            return 0;
        }
        double weight = 1.0;
        for (Wc c : list) {
            int link = rules.weight(c.id(), ANY);
            if (link <= 0) {
                return 0;
            }
            weight *= (double) link / SocketRules.DEFAULT_SELF_WEIGHT;
        }
        return weight;
    }
    // ---------- Постепенный рост для измерения ----------

    /** Состояние для сохранения на диск. */
    public record SavedState(long seed, List<Placement> placements, List<Long> finalized) {}

    private final List<Placed> live = new ArrayList<>();
    private final List<Open> liveFrontier = new ArrayList<>();
    private final Map<Long, List<Placed>> grid = new HashMap<>();
    // Чанки, которые уже сгенерированы: новые модули не могут на них заходить
    private final Set<Long> finalized = new HashSet<>();
    private long liveSeed;
    private int maxExtent;

    public static GrowthGenerator session(List<Piece> pieces, SocketRules rules, long seed) {
        GrowthGenerator g = new GrowthGenerator(pieces, rules, new Random(seed));
        g.liveSeed = seed;
        for (Oriented o : g.all) {
            g.maxExtent = Math.max(g.maxExtent, Math.max(o.dx(), o.dz()));
        }
        return g;
    }

    private static long cellKey(int cx, int cz) {
        return ((long) cx << 32) | (cz & 0xffffffffL);
    }

    private void addLive(Placed p) {
        live.add(p);
        for (int cx = Math.floorDiv(p.x, 16); cx <= Math.floorDiv(p.x + p.dx() - 1, 16); cx++) {
            for (int cz = Math.floorDiv(p.z, 16); cz <= Math.floorDiv(p.z + p.dz() - 1, 16); cz++) {
                grid.computeIfAbsent(cellKey(cx, cz), k -> new ArrayList<>()).add(p);
            }
        }
    }

    // Модули, которые могут оказаться в прямоугольнике (с запасом в один блок)
    private List<Placed> nearby(int minX, int minZ, int maxX, int maxZ) {
        LinkedHashSet<Placed> set = new LinkedHashSet<>();
        for (int cx = Math.floorDiv(minX - 1, 16); cx <= Math.floorDiv(maxX + 1, 16); cx++) {
            for (int cz = Math.floorDiv(minZ - 1, 16); cz <= Math.floorDiv(maxZ + 1, 16); cz++) {
                List<Placed> list = grid.get(cellKey(cx, cz));
                if (list != null) {
                    set.addAll(list);
                }
            }
        }
        return new ArrayList<>(set);
    }

    private static int[] connRect(Wc c) {
        return c.face() % 2 == 0
            ? new int[]{c.lo(), c.plane(), c.hi(), c.plane()}
            : new int[]{c.plane(), c.lo(), c.plane(), c.hi()};
    }

    private List<Placed> nearConn(Wc c, int margin) {
        int[] r = connRect(c);
        return nearby(r[0] - margin, r[1] - margin, r[2] + margin, r[3] + margin);
    }

    private static boolean within(Wc c, int minX, int minZ, int maxX, int maxZ) {
        int[] r = connRect(c);
        return r[2] >= minX && r[0] <= maxX && r[3] >= minZ && r[1] <= maxZ;
    }

    private boolean touchesFinalized(Placed b) {
        for (int cx = Math.floorDiv(b.x, 16); cx <= Math.floorDiv(b.x + b.dx() - 1, 16); cx++) {
            for (int cz = Math.floorDiv(b.z, 16); cz <= Math.floorDiv(b.z + b.dz() - 1, 16); cz++) {
                if (finalized.contains(cellKey(cx, cz))) {
                    return true;
                }
            }
        }
        return false;
    }

    private Placement toPlacement(Placed p) {
        return new Placement(p.o.piece().name(), p.o.rotation(), p.x, p.y, p.z, p.dx(), p.dy(), p.dz());
    }

    /** Ставит стартовый модуль в (0, 0, 0). false, если нет подходящего (нужен хотя бы один стык). */
    public synchronized boolean begin(String startName) {
        List<Oriented> starts = new ArrayList<>();
        for (Oriented o : all) {
            if (o.rotation() == 0 && !o.connectors().isEmpty()
                && (startName == null || o.piece().name().equals(startName))) {
                starts.add(o);
            }
        }
        if (starts.isEmpty()) {
            return false;
        }
        double total = 0;
        for (Oriented o : starts) {
            total += o.piece().weight();
        }
        double pick = random.nextDouble() * total;
        Oriented start = starts.get(starts.size() - 1);
        for (Oriented o : starts) {
            pick -= o.piece().weight();
            if (pick <= 0) {
                start = o;
                break;
            }
        }
        Placed first = new Placed(start, 0, 0, 0);
        addLive(first);
        for (Wc wc : first.conns) {
            liveFrontier.add(new Open(first, wc));
        }
        return true;
    }

    public synchronized Placement first() {
        return toPlacement(live.get(0));
    }

    // Один шаг роста от свободного стыка; у каждого стыка свой генератор случайных чисел
    private void processLive(Open open) {
        Wc a = open.wc();
        long h = liveSeed;
        h = h * 31 + a.face();
        h = h * 31 + a.plane();
        h = h * 31 + a.lo();
        h = h * 31 + a.yLo();
        random = new Random(h);

        List<Placed> near = nearConn(a, maxExtent + 1);
        if (hasPartner(a, open.owner(), near)) {
            return;
        }
        Placed next = chooseNext(open, near);
        if (next == null) {
            return;
        }
        addLive(next);
        for (Wc wc : next.conns) {
            if (!hasPartner(wc, next, nearConn(wc, 1))) {
                liveFrontier.add(new Open(next, wc));
            }
        }
    }

    /**
     * Доращивает структуру вокруг чанка, помечает чанк готовым и возвращает модули, которые в него попадают.
     * Вызывается из потоков генерации мира, поэтому synchronized.
     */
    public synchronized List<Placement> chunkPlacements(int cx, int cz) {
        int minX = cx * 16;
        int minZ = cz * 16;
        int maxX = minX + 15;
        int maxZ = minZ + 15;

        if (!finalized.contains(cellKey(cx, cz))) {
            int margin = maxExtent * 2;
            boolean progress = true;
            while (progress) {
                progress = false;
                for (int i = 0; i < liveFrontier.size(); i++) {
                    Open open = liveFrontier.get(i);
                    if (!within(open.wc(), minX - margin, minZ - margin, maxX + margin, maxZ + margin)) {
                        continue;
                    }
                    liveFrontier.set(i, liveFrontier.get(liveFrontier.size() - 1));
                    liveFrontier.remove(liveFrontier.size() - 1);
                    processLive(open);
                    progress = true;
                    break;
                }
            }
            finalized.add(cellKey(cx, cz));
        }

        List<Placement> result = new ArrayList<>();
        for (Placed p : nearby(minX, minZ, maxX, maxZ)) {
            if (p.x <= maxX && minX < p.x + p.dx() && p.z <= maxZ && minZ < p.z + p.dz()) {
                result.add(toPlacement(p));
            }
        }
        return result;
    }

    public synchronized SavedState exportState() {
        List<Placement> list = new ArrayList<>();
        for (Placed p : live) {
            list.add(toPlacement(p));
        }
        return new SavedState(liveSeed, list, new ArrayList<>(finalized));
    }

    private Oriented find(String name, int rotation) {
        for (Oriented o : all) {
            if (o.piece().name().equals(name) && o.rotation() == rotation) {
                return o;
            }
        }
        return null;
    }

    /** Восстанавливает структуру из сохранённого состояния; свободные стыки находятся заново. */
    public synchronized boolean importState(SavedState state) {
        if (state == null || state.placements() == null || state.placements().isEmpty()) {
            return false;
        }
        live.clear();
        liveFrontier.clear();
        grid.clear();
        finalized.clear();
        for (Placement pl : state.placements()) {
            Oriented o = find(pl.name(), pl.rotation());
            if (o != null) {
                addLive(new Placed(o, pl.x(), pl.y(), pl.z()));
            }
        }
        if (state.finalized() != null) {
            finalized.addAll(state.finalized());
        }
        for (Placed p : live) {
            for (Wc wc : p.conns) {
                if (!hasPartner(wc, p, nearConn(wc, 1))) {
                    liveFrontier.add(new Open(p, wc));
                }
            }
        }
        return !live.isEmpty();
    }
}