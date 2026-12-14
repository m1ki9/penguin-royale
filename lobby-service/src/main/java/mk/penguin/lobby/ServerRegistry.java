package mk.penguin.lobby;

import mk.penguin.common.Api;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class ServerRegistry {
    private static final Logger log = LoggerFactory.getLogger(ServerRegistry.class);
    private static final long TTL_MS = 3_000;

    public record Node(String id, String url, boolean up, long age, Api.ServerStats stats) {
    }

    private record Entry(Api.Heartbeat hb, long seen) {
    }

    private final Map<String, Entry> nodes = new ConcurrentHashMap<>();
    private final Set<String> down = ConcurrentHashMap.newKeySet();
    private final EventLog events;

    ServerRegistry(EventLog events) {
        this.events = events;
    }

    public void register(Api.Heartbeat hb) {
        var prev = nodes.put(hb.serverId(), new Entry(hb, System.currentTimeMillis()));
        if (prev == null || down.remove(hb.serverId())) {
            log.info("node {} joined ({})", hb.serverId(), hb.url());
            events.log("Game server " + hb.serverId() + (prev == null ? " joined" : " is back up"));
        }
    }

    @Scheduled(fixedRate = 1000)
    void checkDown() {
        long now = System.currentTimeMillis();
        nodes.forEach((id, e) -> {
            if (now - e.seen() > TTL_MS && down.add(id)) {
                log.warn("node {} stopped sending heartbeats", id);
                events.log("Game server " + id + " is down");
            }
        });
    }

    public List<Api.Heartbeat> alive() {
        long now = System.currentTimeMillis();
        return nodes.values().stream().filter(e -> now - e.seen() <= TTL_MS).map(Entry::hb)
                .sorted(Comparator.comparing(Api.Heartbeat::serverId)).toList();
    }

    public Api.Heartbeat get(String serverId) {
        return alive().stream().filter(h -> h.serverId().equals(serverId)).findFirst().orElse(null);
    }

    public List<Api.Heartbeat> candidates() {
        var list = new ArrayList<>(alive().stream().filter(h -> h.activeMatches() < h.capacity()).toList());
        Collections.shuffle(list);
        list.sort(Comparator.comparingInt(Api.Heartbeat::connections));
        return list;
    }

    public List<Node> view() {
        long now = System.currentTimeMillis();
        return nodes.values().stream().sorted(Comparator.comparing(e -> e.hb().serverId())).map(e -> {
            boolean up = now - e.seen() <= TTL_MS;
            return new Node(e.hb().serverId(), e.hb().url(), up, now - e.seen(), up ? e.hb().stats() : null);
        }).toList();
    }
}
