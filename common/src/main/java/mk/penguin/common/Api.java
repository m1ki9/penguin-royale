package mk.penguin.common;

import java.util.List;

/** Internal REST messages between the services. */
public final class Api {
    private Api() {
    }

    public record MatchPlayerRef(String playerId, String name) {
    }

    public record CreateMatchReq(String matchId, List<MatchPlayerRef> players) {
    }

    public record CreateMatchRes(String matchId, String wsUrl) {
    }

    /** Sent by the game server to stats when a match is over. */
    public record ResultReq(String matchId, long startedAt, long endedAt, String winnerId, List<Msg.RankEntry> ranking) {
    }
}
