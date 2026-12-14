package mk.penguin.game;

import mk.penguin.common.Api;
import mk.penguin.common.Rules;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class MatchController {
    private final MatchManager manager;
    private final String wsUrl;

    MatchController(MatchManager manager, @Value("${game.public-ws-url}") String wsUrl) {
        this.manager = manager;
        this.wsUrl = wsUrl;
    }

    @GetMapping("/internal/stats")
    Api.ServerStats stats() {
        return manager.stats();
    }

    @PostMapping("/internal/matches")
    ResponseEntity<Api.CreateMatchRes> create(@RequestBody Api.CreateMatchReq req) {
        if (req.matchId() == null || req.players() == null || req.players().isEmpty()
                || req.players().size() > Rules.MAX_PLAYERS)
            return ResponseEntity.badRequest().build();
        if (manager.create(req) == null)
            return ResponseEntity.status(HttpStatus.CONFLICT).build();
        return ResponseEntity.status(HttpStatus.CREATED).body(new Api.CreateMatchRes(req.matchId(), wsUrl));
    }
}
