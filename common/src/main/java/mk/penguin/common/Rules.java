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

    public static final int DASH_CHARGE_TICKS = 20;
    public static final int DASH_MIN_TICKS = 3;
    public static final double DASH_MIN_SPEED = 180;
    public static final double DASH_MAX_SPEED = 450;
    public static final double CHARGE_ACCEL_MULT = 0.5;
    public static final int DASH_COOLDOWN_TICKS = 40;

    public static final double PLAYER_RADIUS = 16;
    public static final int MAX_QUEUED_INPUTS = 4;
    public static final double PUSH_FACTOR = 1.9;
    public static final double PUSH_BASE = 160;
    public static final int HIT_COOLDOWN_TICKS = 6;
    public static final long PUSH_CREDIT_TICKS = 3L * TICK_RATE;

    public static final int MIN_PLAYERS = 4;
    public static final int MAX_PLAYERS = 8;
    public static final long CONNECT_MS = 3_000;
    public static final long COUNTDOWN_MS = 3_000;
    public static final long MATCH_MS = 180_000;
    public static final long RESULTS_MS = 8_000;

    public static final double ICE_START = 400;
    public static final double ICE_MIN = 110;
    public static final long[] SHRINK_AT_MS = { 30_000, 60_000, 90_000, 120_000 };
    public static final double[] SHRINK_RADIUS = { 320, 240, 170, 110 };
    public static final long SHRINK_WARN_MS = 3_000;
    public static final long SUDDEN_DEATH_MS = 30_000;
    public static final long FIRST_HOLE_MS = 15_000;
    public static final long HOLE_WARN_MS = 2_000;
    public static final int MAX_HOLES = 6;
    public static final double HOLE_MIN_R = 30;
    public static final double HOLE_MAX_R = 50;
    public static final double HOLE_EDGE_GAP = 40;
    public static final double SPAWN_RING = 0.55;

    public static final String[] COLORS = { "red", "blue", "green", "yellow", "purple", "orange", "pink", "cyan" };
}