package mk.penguin.game;

import mk.penguin.common.Msg;
import mk.penguin.common.Rules;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiPredicate;

final class Collisions {
    private final Map<String, Long> lastHit = new HashMap<>();

    List<Msg.Collision> resolve(List<Player> players, long tick, BiPredicate<Player, Player> handles) {
        var hits = new ArrayList<Msg.Collision>();
        for (int i = 0; i < players.size(); i++) {
            Player a = players.get(i);
            if (!a.alive)
                continue;
            for (int j = i + 1; j < players.size(); j++) {
                Player b = players.get(j);
                if (!b.alive || !handles.test(a, b))
                    continue;
                Msg.Collision hit = collide(a, b, tick);
                if (hit != null)
                    hits.add(hit);
            }
        }
        return hits;
    }

    private Msg.Collision collide(Player a, Player b, long tick) {
        double dx = b.x - a.x, dy = b.y - a.y, distance = Math.hypot(dx, dy);
        double minDistance = 2 * Rules.PLAYER_RADIUS;
        if (distance >= minDistance)
            return null;

        double nx = distance > 1e-6 ? dx / distance : 1;
        double ny = distance > 1e-6 ? dy / distance : 0;

        double half = (minDistance - distance) / 2;
        a.x -= nx * half;
        a.y -= ny * half;
        b.x += nx * half;
        b.y += ny * half;

        double aToward = a.vx * nx + a.vy * ny;
        double bToward = -(b.vx * nx + b.vy * ny);
        double closing = aToward + bToward;
        String key = a.id.compareTo(b.id) < 0 ? a.id + "|" + b.id : b.id + "|" + a.id;
        Long last = lastHit.get(key);
        if (closing <= 0 || (last != null && tick - last < Rules.HIT_COOLDOWN_TICKS))
            return null;
        lastHit.put(key, tick);

        boolean aPushes = aToward >= bToward;
        double fast = Math.max(aToward, bToward), slow = Math.min(aToward, bToward);
        double victimShare = 0.5 + 0.5 * Math.max(0, Math.min(1, (fast - slow) / (fast + slow)));
        double total = Rules.PUSH_BASE + Rules.PUSH_FACTOR * closing;

        double aShare = aPushes ? 1 - victimShare : victimShare;
        a.vx -= nx * total * aShare;
        a.vy -= ny * total * aShare;
        b.vx += nx * total * (1 - aShare);
        b.vy += ny * total * (1 - aShare);

        Player pusher = aPushes ? a : b, victim = aPushes ? b : a;
        victim.lastHitBy = pusher.id;
        victim.lastHitTick = tick;
        return new Msg.Collision(pusher.id, victim.id, (a.x + b.x) / 2, (a.y + b.y) / 2, closing);
    }
}
