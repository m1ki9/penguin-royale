package mk.penguin.common;

import java.util.Collection;
import java.util.List;

public final class Wire {
    private Wire() {
    }

    public static final long PEER_TIMEOUT_MS = 2200;

    public record Rec(String id, double x, double y, double vx, double vy, boolean alive, int ch, int cd, boolean c) {
    }

    public record Ev(String type, Object data, long tick) {
    }

    public record Push(String tg, double dx, double dy, double dvx, double dvy, String by) {
    }

    public record Peer(String t, String m, String n, String proof, List<Rec> recs, List<Ev> ev, Push push) {
        public static Peer of(String t, String m, String n) {
            return new Peer(t, m, n, null, null, null, null);
        }
    }

    public static String ownerOf(String key, Collection<String> nodeIds) {
        String best = null;
        long bestWeight = -1;
        for (String n : nodeIds) {
            long w = hash32(key + "|" + n);
            if (w > bestWeight || w == bestWeight && n.compareTo(best) < 0) {
                bestWeight = w;
                best = n;
            }
        }
        return best;
    }

    static long hash32(String s) {
        int h = 0x811C9DC5;
        for (int i = 0; i < s.length(); i++) {
            h ^= s.charAt(i);
            h *= 16777619;
        }
        return h & 0xFFFFFFFFL;
    }
}
