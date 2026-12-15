package mk.penguin.lobby;

import mk.penguin.common.Api;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class RejoinController {
    private final Matchmaker matchmaker;

    RejoinController(Matchmaker matchmaker) {
        this.matchmaker = matchmaker;
    }

    @PostMapping("/api/rejoin")
    ResponseEntity<Api.RejoinRes> rejoin(@RequestBody Api.RejoinReq req) {
        String node = matchmaker.rejoin(req.matchId(), req.token());
        if (node == null)
            return ResponseEntity.status(HttpStatus.NOT_FOUND).build();
        if (node.isEmpty())
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
        return ResponseEntity.ok(new Api.RejoinRes("/ws/game/" + node));
    }
}
