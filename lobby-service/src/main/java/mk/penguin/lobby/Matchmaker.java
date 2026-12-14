package mk.penguin.lobby;

import mk.penguin.common.Api;
import mk.penguin.common.Json;
import mk.penguin.common.MessageType;
import mk.penguin.common.Msg;
import mk.penguin.common.Rules;
import mk.penguin.common.Tokens;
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
import java.util.UUID;

/**
 * The waiting queue. Every second: a match starts when MIN_PLAYERS are waiting (up to MAX_PLAYERS),
 * or when the first one has waited wait-ms (bots fill the rest on the game server).
 */
@Component
public class Matchmaker {
    private static final Logger log = LoggerFactory.getLogger(Matchmaker.class);
    private static final long TOKEN_TTL_MS = 15 * 60_000L; // covers the whole match

    public record Waiting(String playerId, String name, WebSocketSession session, long joinedAt) {
    }

    private final LinkedHashMap<String, Waiting> queue = new LinkedHashMap<>(); // by session id, oldest first
    private final RestClient rest;
    private final String gameUrl;
    private final String secret;
    private final long waitMs;
    private final EventLog events;

    Matchmaker(@Value("${lobby.game-url}") String gameUrl,
            @Value("${lobby.secret}") String secret,
            @Value("${lobby.wait-ms:30000}") long waitMs,
            EventLog events) {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(1000);
        factory.setReadTimeout(2000);
        this.rest = RestClient.builder().requestFactory(factory).build();
        this.gameUrl = gameUrl;
        this.secret = secret;
        this.waitMs = waitMs;
        this.events = events;
    }

    public synchronized int queueSize() {
        return queue.size();
    }

    /** @return false if this player is already waiting (e.g. in another tab): one player can't be twice in a match. */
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
            createMatch(batch); // outside the lock: it calls the game server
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

    /** Ask the game server for a match, then send every player MATCH_FOUND with their own token. */
    void createMatch(List<Waiting> humans) {
        String matchId = UUID.randomUUID().toString();
        var refs = humans.stream().map(h -> new Api.MatchPlayerRef(h.playerId(), h.name())).toList();
        Api.CreateMatchRes res;
        try {
            res = rest.post().uri(gameUrl + "/internal/matches").body(new Api.CreateMatchReq(matchId, refs))
                    .retrieve().body(Api.CreateMatchRes.class);
        } catch (Exception e) {
            log.warn("game server refused match: {}", e.getMessage());
            res = null;
        }
        if (res == null) {
            events.log("Game server unreachable: " + humans.size() + " player(s) back in the queue");
            requeue(humans);
            humans.forEach(h -> send(h.session(), MessageType.ERROR, new Msg.Error("NO_SERVER", "No game server, still waiting...")));
            return;
        }
        long exp = System.currentTimeMillis() + TOKEN_TTL_MS;
        for (Waiting h : humans)
            send(h.session(), MessageType.MATCH_FOUND, new Msg.MatchFound(matchId, res.wsUrl(), Tokens.issue(secret, matchId, h.playerId(), exp)));
        log.info("match {} started with {} player(s)", matchId, humans.size());
        int bots = Rules.MAX_PLAYERS - humans.size();
        events.log("Match " + matchId.substring(0, 8) + " started: "
                + String.join(", ", humans.stream().map(Waiting::name).toList()) + (bots > 0 ? " + " + bots + " bots" : ""));
    }

    /** The game server is down: put the players back at the front of the queue, still connected ones only. */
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
