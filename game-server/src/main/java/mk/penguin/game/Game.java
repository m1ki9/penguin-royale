package mk.penguin.game;

import mk.penguin.common.Json;
import mk.penguin.common.MessageType;
import mk.penguin.common.Msg;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class Game {
    private final Map<String, Player> players = new ConcurrentHashMap<>();
    private final Map<String, WebSocketSession> sessions = new ConcurrentHashMap<>();

    void join(WebSocketSession session) {
        Player player = new Player(session.getId());
        players.put(player.id, player);
        sessions.put(player.id, session);
        send(session, Json.pack(MessageType.WELCOME, new Msg.Welcome(player.id)));
    }

    void leave(WebSocketSession session) {
        players.remove(session.getId());
        sessions.remove(session.getId());
    }

    void input(WebSocketSession session, Msg.Input input) {
        Player player = players.get(session.getId());
        if (player != null) player.input = input;
    }

    @Scheduled(fixedRate = 50)
    void tick() {
        var states = new ArrayList<Msg.PlayerState>();
        for (Player p : players.values()) {
            p.step();
            states.add(p.toState());
        }
        String json = Json.pack(MessageType.STATE, new Msg.State(states));
        sessions.values().forEach(s -> send(s, json));
    }

    private void send(WebSocketSession session, String json) {
        try {
            synchronized (session) {
                if (session.isOpen()) session.sendMessage(new TextMessage(json));
            }
        } catch (IOException e) {
            leave(session);
        }
    }
}
