package mk.penguin.lobby;

import mk.penguin.common.Api;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class InternalController {
    private final ServerRegistry registry;

    InternalController(ServerRegistry registry) {
        this.registry = registry;
    }

    @PostMapping("/internal/register")
    public Api.RegisterRes register(@RequestBody Api.Heartbeat hb) {
        registry.register(hb);
        return new Api.RegisterRes(registry.alive().stream().map(h -> new Api.NodeRef(h.serverId(), h.url())).toList());
    }
}
