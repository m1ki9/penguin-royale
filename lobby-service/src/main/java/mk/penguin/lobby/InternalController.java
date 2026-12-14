package mk.penguin.lobby;

import mk.penguin.common.Api;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class InternalController {
    private final ServerRegistry registry;

    InternalController(ServerRegistry registry) {
        this.registry = registry;
    }

    @PostMapping("/internal/register")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void register(@RequestBody Api.Heartbeat hb) {
        registry.register(hb);
    }
}
