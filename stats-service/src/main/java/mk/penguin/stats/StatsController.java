package mk.penguin.stats;

import mk.penguin.common.Api;
import mk.penguin.common.Msg;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;

@RestController
public class StatsController {
    private final PlayerRepo players;
    private final MatchRepo matches;
    private final MatchPlayerRepo matchPlayers;

    StatsController(PlayerRepo players, MatchRepo matches, MatchPlayerRepo matchPlayers) {
        this.players = players;
        this.matches = matches;
        this.matchPlayers = matchPlayers;
    }

    public record LeaderEntry(String playerId, String name, long matches, long wins, long pushes) {
    }

    /** Called by the game server. Idempotent: 201 the first time, 200 if this matchId is already saved. */
    @PostMapping("/internal/results")
    @Transactional
    public ResponseEntity<Void> results(@RequestBody Api.ResultReq req) {
        if (req.matchId() == null || req.ranking() == null)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "matchId and ranking required");
        if (matches.existsById(req.matchId()))
            return ResponseEntity.ok().build();
        matches.save(new GameMatch(req.matchId(), Instant.ofEpochMilli(req.startedAt()),
                Instant.ofEpochMilli(req.endedAt()), req.winnerId()));
        for (Msg.RankEntry r : req.ranking()) {
            var p = players.findById(r.playerId()).orElseGet(() -> new Player(r.playerId(), r.name()));
            p.name = r.name(); // the latest name counts
            players.save(p);
            matchPlayers.save(new MatchPlayer(req.matchId(), r.playerId(), r.place(), r.pushes(), r.survivedMs()));
        }
        return ResponseEntity.status(HttpStatus.CREATED).build();
    }

    @GetMapping("/api/leaderboard")
    public List<LeaderEntry> leaderboard(@RequestParam(defaultValue = "20") int limit) {
        return matchPlayers.leaderboard(PageRequest.of(0, Math.max(1, Math.min(limit, 100)))).stream()
                .map(r -> new LeaderEntry(r.getPlayerId(), r.getName(), r.getMatches(), r.getWins(), r.getPushes()))
                .toList();
    }
}
