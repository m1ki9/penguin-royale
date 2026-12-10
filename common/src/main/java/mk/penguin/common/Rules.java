package mk.penguin.common;

public final class Rules {
    private Rules() {}

    public static final int TICK_RATE = 20;
    public static final long TICK_MS = 1000 / TICK_RATE;
    public static final double DT = 1.0 / TICK_RATE;

    public static final double ACCEL = 900;
    public static final double MAX_SPEED = 220;
    public static final double FRICTION = 0.94;

    public static final double ICE_START = 400;
}
