package mk.penguin.stats;

import mk.penguin.common.Api;
import mk.penguin.common.Msg;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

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

    public record PlayerSummary(String playerId, String name, long matches, long wins, long pushes,
            double avgPlace, int bestPlace, long longestSurvivedMs) {
    }

    public record MatchSummary(String matchId, Instant startedAt, Instant endedAt, boolean won,
            int place, int pushes, long survivedMs) {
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

    /** One player's totals; 404 if they have no saved matches yet. */
    @GetMapping("/api/players/{id}")
    public PlayerSummary player(@PathVariable String id) {
        var mine = matchPlayers.findByPlayerId(id);
        var player = players.findById(id).orElse(null);
        if (mine.isEmpty() || player == null)
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        long wins = mine.stream().filter(mp -> mp.place == 1).count();
        int pushes = mine.stream().mapToInt(mp -> mp.pushes).sum();
        double avgPlace = mine.stream().mapToInt(mp -> mp.place).average().orElse(0);
        int best = mine.stream().mapToInt(mp -> mp.place).min().orElse(0);
        long longest = mine.stream().mapToLong(mp -> mp.survivedMs).max().orElse(0);
        return new PlayerSummary(id, player.name, mine.size(), wins, pushes, Math.round(avgPlace * 10) / 10.0, best, longest);
    }

    /** One player's latest matches, newest first. */
    @GetMapping("/api/players/{id}/matches")
    public List<MatchSummary> playerMatches(@PathVariable String id, @RequestParam(defaultValue = "10") int limit) {
        var mine = matchPlayers.findByPlayerId(id);
        Map<String, GameMatch> byId = matches.findAllById(mine.stream().map(mp -> mp.matchId).toList()).stream()
                .collect(Collectors.toMap(m -> m.id, Function.identity()));
        return mine.stream()
                .filter(mp -> byId.containsKey(mp.matchId))
                .map(mp -> {
                    var m = byId.get(mp.matchId);
                    return new MatchSummary(m.id, m.startedAt, m.endedAt, id.equals(m.winnerId), mp.place, mp.pushes, mp.survivedMs);
                })
                .sorted(Comparator.comparing(MatchSummary::endedAt).reversed())
                .limit(Math.max(1, Math.min(limit, 50)))
                .toList();
    }

    @GetMapping("/api/leaderboard")
    public List<LeaderEntry> leaderboard(@RequestParam(defaultValue = "20") int limit) {
        return matchPlayers.leaderboard(PageRequest.of(0, Math.max(1, Math.min(limit, 100)))).stream()
                .map(r -> new LeaderEntry(r.getPlayerId(), r.getName(), r.getMatches(), r.getWins(), r.getPushes()))
                .toList();
    }
}
