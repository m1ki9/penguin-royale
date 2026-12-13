package mk.penguin.game;

import mk.penguin.common.Msg;
import mk.penguin.common.Rules;

import java.util.Collection;
import java.util.List;
import java.util.Random;

final class Bots {
    private static final double CHASE_RANGE = 320;
    private static final long GRACE_TICKS = 30;
    private static final int THINK_EVERY = 3;
    private static final double MISTAKE_CHANCE = 0.08;
    private static final double DEAD_ZONE = 0.38;

    private final Random rnd = new Random();

    void think(Collection<Player> players, List<Msg.Hole> holes, List<Msg.Crack> cracks, double iceRadius,
            long runTick) {
        if (runTick < GRACE_TICKS)
            return;
        int idx = 0;
        for (Player b : players) {
            if (!b.bot || !b.alive)
                continue;
            idx++;
            if ((runTick + idx) % THINK_EVERY != 0)
                continue;
            steer(b, players, holes, cracks, iceRadius);
        }
    }

    private void steer(Player b, Collection<Player> players, List<Msg.Hole> holes, List<Msg.Crack> cracks,
            double iceRadius) {
        double dist = Math.hypot(b.x, b.y);
        double dx = 0, dy = 0;

        for (var h : holes) {
            double d = Math.hypot(b.x - h.x(), b.y - h.y());
            if (d < h.r() + Rules.PLAYER_RADIUS + 35 && d > 0.001) {
                dx += (b.x - h.x()) / d * 4;
                dy += (b.y - h.y()) / d * 4;
            }
        }
        for (var c : cracks) {
            double d = Math.hypot(b.x - c.x(), b.y - c.y());
            if (d < c.r() + Rules.PLAYER_RADIUS + 50 && d > 0.001) {
                dx += (b.x - c.x()) / d * 4;
                dy += (b.y - c.y()) / d * 4;
            }
        }

        boolean outward = dist > 1 && (b.vx * b.x + b.vy * b.y) > 0;
        double margin = outward ? 110 : 60;
        if (dist > iceRadius - margin && dist > 1) {
            dx += -b.x / dist * 5;
            dy += -b.y / dist * 5;
        } else {

            Player target = null;
            double best = CHASE_RANGE;
            for (Player e : players) {
                if (e == b || !e.alive)
                    continue;
                double d = Math.hypot(e.x - b.x, e.y - b.y);
                if (d < best) {
                    best = d;
                    target = e;
                }
            }
            if (target != null && best > 1) {
                dx += (target.x - b.x) / best;
                dy += (target.y - b.y) / best;
            } else if (dist > 40) { // nobody to push: drift to the centre
                dx += -b.x / dist * 0.6;
                dy += -b.y / dist * 0.6;
            }
        }

        if (rnd.nextDouble() < MISTAKE_CHANCE) {
            double a = rnd.nextDouble() * 2 * Math.PI;
            dx = Math.cos(a);
            dy = Math.sin(a);
        }

        double len = Math.hypot(dx, dy);
        if (len < 0.15) {
            b.input = new Msg.Input(false, false, false, false, false);
            return;
        }
        double nx = dx / len, ny = dy / len;
        b.input = new Msg.Input(ny < -DEAD_ZONE, ny > DEAD_ZONE, nx < -DEAD_ZONE, nx > DEAD_ZONE, false);
    }
}