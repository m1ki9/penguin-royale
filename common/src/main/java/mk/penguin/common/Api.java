package mk.penguin.common;

import java.util.List;

public final class Api {
    private Api() {
    }

    public record MatchPlayerRef(String playerId, String name, String home) {
    }

    public record CreateMatchReq(String matchId, List<MatchPlayerRef> players, List<String> nodes, long startAt) {
    }

    public record CreateMatchRes(String matchId, String serverId) {
    }

    public record Heartbeat(String serverId, String url, int activeMatches, int capacity, int connections, ServerStats stats) {
    }

    public record NodeRef(String serverId, String url) {
    }

    public record RegisterRes(List<NodeRef> nodes) {
    }

    public record ServerStats(long upSec, double tickAvgMs, double tickMaxMs, int connections,
            double msgInPerSec, double msgOutPerSec, List<PeerView> peers, List<MatchView> matches) {
    }

    public record PeerView(String id, boolean up) {
    }

    public record MatchView(String id, String phase, long timeLeftMs, double iceRadius, List<PlayerView> players) {
    }

    public record PlayerView(String name, boolean bot, boolean alive, boolean connected, String home) {
    }

    public record RejoinReq(String matchId, String token) {
    }

    public record RejoinRes(String serverUrl) {
    }

    public record ResultReq(String matchId, long startedAt, long endedAt, String winnerId, List<Msg.RankEntry> ranking) {
    }
}
