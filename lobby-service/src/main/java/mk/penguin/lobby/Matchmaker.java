package mk.penguin.lobby;

import mk.penguin.common.Api;
import mk.penguin.common.Json;
import mk.penguin.common.MessageType;
import mk.penguin.common.Msg;
import mk.penguin.common.Rules;
import mk.penguin.common.Tokens;
import mk.penguin.common.Wire;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

@Component
public class Matchmaker {
    private static final Logger log = LoggerFactory.getLogger(Matchmaker.class);
    private static final long TOKEN_TTL_MS = 15 * 60_000L;
    private static final int MAX_NODES_PER_MATCH = 3;

    public record Waiting(String playerId, String name, WebSocketSession session, long joinedAt) {
    }

    private record Active(Api.CreateMatchReq req, long createdAt) {
    }

    private final LinkedHashMap<String, Waiting> queue = new LinkedHashMap<>();
    private final Map<String, Active> active = new ConcurrentHashMap<>();
    private final RestClient rest;
    private final ServerRegistry registry;
    private final String secret;
    private final long waitMs;
    private final EventLog events;

    Matchmaker(ServerRegistry registry,
            @Value("${lobby.secret}") String secret,
            @Value("${lobby.wait-ms:30000}") long waitMs,
            EventLog events) {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(1000);
        factory.setReadTimeout(2000);
        this.rest = RestClient.builder().requestFactory(factory).build();
        this.registry = registry;
        this.secret = secret;
        this.waitMs = waitMs;
        this.events = events;
    }

    public String rejoin(String matchId, String token) {
        Active a = matchId == null ? null : active.get(matchId);
        String playerId = a == null ? null : Tokens.verify(secret, token, matchId);
        if (playerId == null)
            return null;
        var ref = a.req().players().stream().filter(p -> p.playerId().equals(playerId)).findFirst().orElse(null);
        if (ref == null)
            return null;
        var up = registry.alive().stream().map(Api.Heartbeat::serverId).collect(Collectors.toSet());
        var live = a.req().nodes().stream().filter(up::contains).toList();
        if (live.isEmpty())
            return "";
        if (live.contains(ref.home()))
            return ref.home();
        String node = Wire.ownerOf(playerId, live);
        events.log(ref.name() + " rejoined match " + matchId.substring(0, 8) + " on " + node + " (" + ref.home() + " is down)");
        return node;
    }

    public synchronized int queueSize() {
        return queue.size();
    }

    public synchronized boolean join(Waiting w) {
        if (queue.values().stream().anyMatch(q -> q.playerId().equals(w.playerId())))
            return false;
        queue.put(w.session().getId(), w);
        events.log(w.name() + " joined the queue (" + queue.size() + " waiting)");
        broadcastStatus(System.currentTimeMillis());
        return true;
    }

    public synchronized void leave(String sessionId) {
        Waiting w = queue.remove(sessionId);
        if (w != null) {
            events.log(w.name() + " left the queue");
            broadcastStatus(System.currentTimeMillis());
        }
    }

    @Scheduled(fixedRate = 1000)
    public void tick() {
        long cutoff = System.currentTimeMillis() - TOKEN_TTL_MS;
        active.values().removeIf(a -> a.createdAt() < cutoff);
        List<Waiting> batch = null;
        synchronized (this) {
            if (queue.isEmpty())
                return;
            long now = System.currentTimeMillis();
            long oldestWait = now - queue.values().iterator().next().joinedAt();
            int n = queue.size();
            if (n >= Rules.MIN_PLAYERS)
                batch = take(Math.min(n, Rules.MAX_PLAYERS));
            else if (oldestWait >= waitMs)
                batch = take(n);
            else
                broadcastStatus(now);
        }
        if (batch != null)
            createMatch(batch);
    }

    private List<Waiting> take(int count) {
        var it = queue.values().iterator();
        List<Waiting> out = new ArrayList<>();
        while (it.hasNext() && out.size() < count) {
            out.add(it.next());
            it.remove();
        }
        return out;
    }

    private void broadcastStatus(long now) {
        int pos = 1;
        for (Waiting w : queue.values())
            send(w.session(), MessageType.QUEUE_STATUS, new Msg.QueueStatus(pos++, queue.size(), (now - w.joinedAt()) / 1000));
    }

    void createMatch(List<Waiting> humans) {
        var nodes = registry.candidates().stream().limit(MAX_NODES_PER_MATCH).toList();
        for (int attempt = 0; attempt < 2 && !nodes.isEmpty(); attempt++) {
            var ids = nodes.stream().map(Api.Heartbeat::serverId).toList();
            String matchId = UUID.randomUUID().toString();
            var refs = new ArrayList<Api.MatchPlayerRef>();
            for (int i = 0; i < humans.size(); i++)
                refs.add(new Api.MatchPlayerRef(humans.get(i).playerId(), humans.get(i).name(), ids.get(i % ids.size())));
            long startAt = System.currentTimeMillis() + Rules.CONNECT_MS + Rules.COUNTDOWN_MS;
            var req = new Api.CreateMatchReq(matchId, refs, ids, startAt);
            var failed = new ArrayList<Api.Heartbeat>();
            for (var node : nodes) {
                try {
                    rest.post().uri(node.url() + "/internal/matches").body(req).retrieve().toBodilessEntity();
                } catch (Exception e) {
                    log.warn("{} refused match: {}", node.serverId(), e.getMessage());
                    failed.add(node);
                }
            }
            if (failed.isEmpty()) {
                announce(humans, req);
                return;
            }
            nodes = nodes.stream().filter(n -> !failed.contains(n)).toList();
        }
        events.log("No game server available: " + humans.size() + " player(s) back in the queue");
        requeue(humans);
        humans.forEach(h -> send(h.session(), MessageType.ERROR, new Msg.Error("NO_SERVER", "No game server, still waiting...")));
    }

    private void announce(List<Waiting> humans, Api.CreateMatchReq req) {
        long exp = System.currentTimeMillis() + TOKEN_TTL_MS;
        active.put(req.matchId(), new Active(req, System.currentTimeMillis()));
        for (int i = 0; i < humans.size(); i++) {
            Waiting h = humans.get(i);
            String home = req.players().get(i).home();
            send(h.session(), MessageType.MATCH_FOUND,
                    new Msg.MatchFound(req.matchId(), "/ws/game/" + home, Tokens.issue(secret, req.matchId(), h.playerId(), exp)));
        }
        log.info("match {} started on {} with {} player(s)", req.matchId(), req.nodes(), humans.size());
        int bots = Rules.MAX_PLAYERS - humans.size();
        var names = new ArrayList<String>();
        for (var p : req.players())
            names.add(p.name() + " (" + p.home() + ")");
        events.log("Match " + req.matchId().substring(0, 8) + " started on " + String.join(", ", req.nodes()) + ": "
                + String.join(", ", names) + (bots > 0 ? " + " + bots + " bots" : ""));
    }


    private synchronized void requeue(List<Waiting> humans) {
        var others = new LinkedHashMap<>(queue);
        queue.clear();
        humans.stream().filter(h -> h.session().isOpen()).forEach(h -> queue.put(h.session().getId(), h));
        queue.putAll(others);
    }

    static void send(WebSocketSession session, MessageType type, Object data) {
        try {
            synchronized (session) {
                if (session.isOpen())
                    session.sendMessage(new TextMessage(Json.pack(type, data)));
            }
        } catch (Exception e) {
            log.debug("send failed: {}", e.getMessage());
        }
    }
}
