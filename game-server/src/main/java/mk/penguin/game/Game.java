package mk.penguin.game;

import mk.penguin.common.Json;
import mk.penguin.common.MessageType;
import mk.penguin.common.Msg;
import mk.penguin.common.Rules;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.util.UriComponentsBuilder;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class Game {
    private static final int MAX_NAME = 12;

    private final Map<String, Player> players = new ConcurrentHashMap<>();
    private final Map<String, WebSocketSession> sessions = new ConcurrentHashMap<>();
    private double iceRadius = Rules.ICE_START;
    private final Collisions collisions = new Collisions();
    private long tickCount;

    synchronized void join(WebSocketSession session) {
        int slot = freeSlot();
        if (slot < 0) {
            close(session, CloseStatus.POLICY_VIOLATION.withReason("game is full"));
            return;
        }
        double angle = 2 * Math.PI * slot / Rules.COLORS.length;
        double r = Rules.ICE_START * Rules.SPAWN_RING;
        String name = nameFrom(session, "Penguin " + (slot + 1));
        Player player = new Player(session.getId(), name, Rules.COLORS[slot], Math.cos(angle) * r, Math.sin(angle) * r);
        players.put(player.id, player);
        sessions.put(player.id, session);
        send(session, Json.pack(MessageType.WELCOME, new Msg.Welcome(player.id, iceRadius)));
        broadcastPlayers();
    }

    synchronized void leave(WebSocketSession session) {
        boolean removed = players.remove(session.getId()) != null;
        sessions.remove(session.getId());
        if (removed)
            broadcastPlayers();
    }

    void input(WebSocketSession session, Msg.Input input) {
        Player player = players.get(session.getId());
        if (player != null && player.alive)
            player.input = input;
    }

    @Scheduled(fixedRate = 50)
    void tick() {
        var states = new ArrayList<Msg.PlayerState>();
        for (Player p : players.values()) {
            if (p.alive)
                p.step();
        }
        var hits = collisions.resolve(new ArrayList<>(players.values()), ++tickCount);
        resolveFalls();
        for (Msg.Collision hit : hits) {
            String event = Json.pack(MessageType.COLLISION, hit);
            sessions.values().forEach(s -> send(s, event));
        }
        for (Player p : players.values())
            states.add(p.toState());
        String json = Json.pack(MessageType.STATE, new Msg.State(iceRadius, states));
        sessions.values().forEach(s -> send(s, json));
    }

    private void resolveFalls() {
        for (Player p : players.values()) {
            if (p.alive && p.isOffIce(iceRadius)) {
                p.alive = false;
                p.vx = 0;
                p.vy = 0;
            }
        }
    }

    private int freeSlot() {
        var used = players.values().stream().map(p -> p.color).toList();
        for (int i = 0; i < Rules.COLORS.length; i++) {
            if (!used.contains(Rules.COLORS[i]))
                return i;
        }
        return -1;
    }

    private static String nameFrom(WebSocketSession session, String fallback) {
        if (session.getUri() == null)
            return fallback;
        String raw = UriComponentsBuilder.fromUri(session.getUri()).build().getQueryParams().getFirst("name");
        if (raw == null)
            return fallback;
        String name = URLDecoder.decode(raw, StandardCharsets.UTF_8).replaceAll("[^\\p{L}\\p{N} _-]", "").trim();
        if (name.length() > MAX_NAME)
            name = name.substring(0, MAX_NAME).trim();
        return name.isEmpty() ? fallback : name;
    }

    private void broadcastPlayers() {
        var infos = players.values().stream().map(Player::toInfo).toList();
        String json = Json.pack(MessageType.PLAYERS, new Msg.Players(infos));
        sessions.values().forEach(s -> send(s, json));
    }

    private void send(WebSocketSession session, String json) {
        try {
            synchronized (session) {
                if (session.isOpen())
                    session.sendMessage(new TextMessage(json));
            }
        } catch (IOException e) {
            leave(session);
        }
    }

    private static void close(WebSocketSession session, CloseStatus status) {
        try {
            session.close(status);
        } catch (IOException ignored) {
        }
    }
}