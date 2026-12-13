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
}
