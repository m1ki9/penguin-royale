package mk.penguin.lobby;

import mk.penguin.common.Api;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClient;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** GET /api/cluster for dash.html: the queue, the game server(s) with their matches, and recent events. */
@RestController
public class DashboardController {
    /** One game server for now; with the registry there will be several. */
    public record Node(String id, String url, boolean up, Api.ServerStats stats) {
    }

    private final RestClient rest;
    private final String gameUrl;
    private final Matchmaker matchmaker;
    private final EventLog events;
    private volatile Boolean wasUp; // null until the first check

    DashboardController(@Value("${lobby.game-url}") String gameUrl, Matchmaker matchmaker, EventLog events) {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(500);
        factory.setReadTimeout(1000);
        this.rest = RestClient.builder().requestFactory(factory).build();
        this.gameUrl = gameUrl;
        this.matchmaker = matchmaker;
        this.events = events;
    }

    @GetMapping("/api/cluster")
    public Map<String, Object> cluster() {
        Api.ServerStats stats;
        try {
            stats = rest.get().uri(gameUrl + "/internal/stats").retrieve().body(Api.ServerStats.class);
        } catch (Exception e) {
            stats = null;
        }
        boolean up = stats != null;
        if (wasUp != null && wasUp != up)
            events.log("Game server 1 is " + (up ? "up again" : "down"));
        wasUp = up;

        var m = new LinkedHashMap<String, Object>();
        m.put("now", System.currentTimeMillis());
        m.put("queue", matchmaker.queueSize());
        m.put("nodes", List.of(new Node("1", gameUrl, up, stats)));
        m.put("events", events.recent());
        return m;
    }
}
