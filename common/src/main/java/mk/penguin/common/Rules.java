package mk.penguin.common;

public final class Rules {
    private Rules() {
    }

    public static final int TICK_RATE = 20;
    public static final long TICK_MS = 1000 / TICK_RATE;
    public static final double DT = 1.0 / TICK_RATE;

    public static final double ACCEL = 900;
    public static final double MAX_SPEED = 220;
    public static final double FRICTION = 0.94;

    public static final double PLAYER_RADIUS = 16;
    public static final double PUSH_FACTOR = 1.9;
    public static final double PUSH_BASE = 160;
    public static final int HIT_COOLDOWN_TICKS = 6;
    public static final long PUSH_CREDIT_TICKS = 3L * TICK_RATE;

    public static final int MIN_PLAYERS = 2;
    public static final long COUNTDOWN_MS = 3_000;
    public static final long MATCH_MS = 180_000;
    public static final long RESULTS_MS = 8_000;

    public static final double ICE_START = 400;
    public static final double SPAWN_RING = 0.55;

    public static final String[] COLORS = { "red", "blue", "green", "yellow", "purple", "orange", "pink", "cyan" };
}