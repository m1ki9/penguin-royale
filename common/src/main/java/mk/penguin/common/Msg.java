package mk.penguin.common;

import java.util.List;

public final class Msg {
    private Msg() {}

    public record Welcome(String playerId, double iceRadius) {}
    public record Input(boolean up, boolean down, boolean left, boolean right) {}
    public record PlayerState(String id, double x, double y, boolean alive) {}
    public record State(double iceRadius, List<PlayerState> players) {}
}