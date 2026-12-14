package mk.penguin.lobby;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

@RestController
public class DashboardController {
    private final ServerRegistry registry;
    private final Matchmaker matchmaker;
    private final EventLog events;

    DashboardController(ServerRegistry registry, Matchmaker matchmaker, EventLog events) {
        this.registry = registry;
        this.matchmaker = matchmaker;
        this.events = events;
    }

    @GetMapping("/api/cluster")
    public Map<String, Object> cluster() {
        var m = new LinkedHashMap<String, Object>();
        m.put("now", System.currentTimeMillis());
        m.put("queue", matchmaker.queueSize());
        m.put("nodes", registry.view());
        m.put("events", events.recent());
        return m;
    }
}
