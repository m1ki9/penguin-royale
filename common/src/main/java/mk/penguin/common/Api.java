package mk.penguin.common;

import java.util.List;

public final class Api {
    private Api() {
    }

    public record MatchPlayerRef(String playerId, String name) {
    }

    public record CreateMatchReq(String matchId, List<MatchPlayerRef> players) {
    }

    public record CreateMatchRes(String matchId, String serverId) {
    }

    public record Heartbeat(String serverId, String url, int activeMatches, int capacity, int connections, ServerStats stats) {
    }

    public record ServerStats(long upSec, double tickAvgMs, double tickMaxMs, int connections,
            double msgInPerSec, double msgOutPerSec, List<MatchView> matches) {
    }

    public record MatchView(String id, String phase, long timeLeftMs, double iceRadius, List<PlayerView> players) {
    }

    public record PlayerView(String name, boolean bot, boolean alive, boolean connected) {
    }

    public record ResultReq(String matchId, long startedAt, long endedAt, String winnerId, List<Msg.RankEntry> ranking) {
    }
}
