package mk.penguin.common;

import java.util.List;

public final class Wire {
    private Wire() {
    }

    public static final long PEER_TIMEOUT_MS = 2200;

    public record Rec(String id, double x, double y, double vx, double vy, boolean alive, int ch, int cd, boolean c) {
    }

    public record Ev(String type, Object data, long tick) {
    }

    public record Peer(String t, String m, String n, String proof, List<Rec> recs, List<Ev> ev) {
        public static Peer of(String t, String m, String n) {
            return new Peer(t, m, n, null, null, null);
        }
    }
}
