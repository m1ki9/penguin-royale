package mk.penguin.game;

import mk.penguin.common.Msg;
import mk.penguin.common.Rules;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Cracks appear on the ice and open into holes after HOLE_WARN_MS. A penguin
 * over a hole falls in.
 */
final class Holes {
    private record Hole(int id, double x, double y, double r) {
    }

    private record Crack(int id, double x, double y, double r, long openAtTick) {
    }

    private final Random rnd = new Random();
    private final List<Hole> holes = new ArrayList<>();
    private final List<Crack> cracks = new ArrayList<>();
    private long nextCrackAtMs = Rules.FIRST_HOLE_MS;
    private int seq;

    void update(long tick, double iceRadius) {
        long t = tick * Rules.TICK_MS;
        var it = cracks.iterator();
        while (it.hasNext()) {
            Crack c = it.next();
            if (tick >= c.openAtTick()) {
                it.remove();
                holes.add(new Hole(c.id(), c.x(), c.y(), c.r()));
            }
        }
        // holes and cracks that end up at the edge go with the ice when it shrinks
        holes.removeIf(h -> Math.hypot(h.x(), h.y()) > iceRadius - 5);
        cracks.removeIf(c -> Math.hypot(c.x(), c.y()) > iceRadius - 5);
        if (t >= nextCrackAtMs && t < Rules.MATCH_MS) {
            nextCrackAtMs = t + (t < 60_000 ? 8_000 + rnd.nextInt(4_001) : 5_000 + rnd.nextInt(3_001));
            spawnCrack(tick, iceRadius);
        }
    }

    private void spawnCrack(long tick, double iceRadius) {
        if (holes.size() + cracks.size() >= Rules.MAX_HOLES)
            return;
        for (int attempt = 0; attempt < 10; attempt++) {
            double r = Rules.HOLE_MIN_R + rnd.nextDouble() * (Rules.HOLE_MAX_R - Rules.HOLE_MIN_R);
            double reach = iceRadius - Rules.HOLE_EDGE_GAP;
            if (reach < 10)
                return;
            double a = rnd.nextDouble() * 2 * Math.PI;
            double d = Math.sqrt(rnd.nextDouble()) * reach; // sqrt: spread evenly over the area, not bunched in the
                                                            // middle
            double x = Math.cos(a) * d, y = Math.sin(a) * d;
            boolean free = holes.stream().noneMatch(h -> Math.hypot(h.x() - x, h.y() - y) < h.r() + r)
                    && cracks.stream().noneMatch(c -> Math.hypot(c.x() - x, c.y() - y) < c.r() + r);
            if (!free)
                continue;
            cracks.add(new Crack(++seq, x, y, r, tick + Rules.HOLE_WARN_MS / Rules.TICK_MS));
            return;
        }
    }

    boolean isOverHole(Player p) {
        return holes.stream().anyMatch(h -> Math.hypot(p.x - h.x(), p.y - h.y()) < h.r());
    }

    List<Msg.Hole> holeStates() {
        return holes.stream().map(h -> new Msg.Hole(h.id(), round(h.x()), round(h.y()), round(h.r()))).toList();
    }

    List<Msg.Crack> crackStates(long tick) {
        return cracks.stream()
                .map(c -> new Msg.Crack(c.id(), round(c.x()), round(c.y()), round(c.r()),
                        Math.max(0, (c.openAtTick() - tick) * Rules.TICK_MS)))
                .toList();
    }

    private static double round(double v) {
        return Math.round(v * 10) / 10.0;
    }
}