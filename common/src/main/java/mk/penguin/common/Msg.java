package mk.penguin.common;

import java.util.List;

public final class Msg {
    private Msg() {
    }

    public record PlayerInfo(String id, String name, String color, boolean bot) {
    }

    public record Players(List<PlayerInfo> players) {
    }

    public record Welcome(String playerId, double iceRadius) {
    }

    public record Input(boolean up, boolean down, boolean left, boolean right, boolean slide) {
    }

    public record PlayerState(String id, double x, double y, boolean alive, int charge, int cooldown) {
    }

    public record State(String phase, double iceRadius, long timeLeftMs, long nextShrinkInMs, long botsInMs,
            List<PlayerState> players, List<Hole> holes, List<Crack> cracks) {
    }

    public record Hole(int id, double x, double y, double r) {
    }

    public record Crack(int id, double x, double y, double r, long inMs) {
    }

    public record Countdown(int secondsLeft) {
    }

    public record Collision(String pusherId, String victimId, double x, double y, double power) {
    }

    public record Dash(String playerId, double x, double y) {
    }

    public record PlayerFell(String playerId, String pushedBy, int place, String reason) {
    }

    public record IceShrinkWarning(double newRadius, long inMs) {
    }

    public record IceShrink(double newRadius) {
    }

    public record RankEntry(String playerId, String name, int place, int pushes, long survivedMs, boolean bot) {
    }

    public record GameOver(String winnerId, List<RankEntry> ranking) {
    }
}