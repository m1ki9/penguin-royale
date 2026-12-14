package mk.penguin.game;

import mk.penguin.common.Api;
import mk.penguin.common.Rules;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class MatchController {
    private final MatchManager manager;

    MatchController(MatchManager manager) {
        this.manager = manager;
    }

    @PostMapping("/internal/matches")
    ResponseEntity<Api.CreateMatchRes> create(@RequestBody Api.CreateMatchReq req) {
        if (req.matchId() == null || req.players() == null || req.players().isEmpty()
                || req.players().size() > Rules.MAX_PLAYERS || req.nodes() == null
                || !req.nodes().contains(manager.serverId()))
            return ResponseEntity.badRequest().build();
        if (manager.isFull())
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
        if (manager.create(req) == null)
            return ResponseEntity.status(HttpStatus.CONFLICT).build();
        return ResponseEntity.status(HttpStatus.CREATED).body(new Api.CreateMatchRes(req.matchId(), manager.serverId()));
    }
}
