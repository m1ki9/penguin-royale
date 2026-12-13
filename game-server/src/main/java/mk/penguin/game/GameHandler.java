package mk.penguin.game;

import mk.penguin.common.Envelope;
import mk.penguin.common.Json;
import mk.penguin.common.MessageType;
import mk.penguin.common.Msg;
import mk.penguin.common.Tokens;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** WebSocket /ws/game: HELLO (matchId + token from the lobby) -> WELCOME, then INPUT. */
@Component
public class GameHandler extends TextWebSocketHandler {
    private record Conn(Match match, String playerId) {
    }

    private final MatchManager manager;
    private final String secret;
    private final Map<String, Conn> conns = new ConcurrentHashMap<>(); // by session id

    GameHandler(MatchManager manager, @Value("${game.secret}") String secret) {
        this.manager = manager;
        this.secret = secret;
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        Envelope env;
        try {
            env = Json.unpack(message.getPayload());
        } catch (IllegalArgumentException e) {
            error(session, "BAD_MESSAGE", "Invalid message");
            return;
        }
        Conn conn = conns.get(session.getId());
        try {
            switch (env.type()) {
                case HELLO -> hello(session, Json.data(env, Msg.Hello.class));
                case INPUT -> {
                    if (conn == null)
                        error(session, "NO_HELLO", "Send HELLO first");
                    else
                        conn.match().input(conn.playerId(), Json.data(env, Msg.Input.class));
                }
                default -> error(session, "UNEXPECTED_TYPE", env.type().name());
            }
        } catch (IllegalArgumentException e) {
            error(session, "BAD_DATA", "Missing fields");
        }
    }

    private void hello(WebSocketSession session, Msg.Hello hello) {
        Match match = manager.get(hello.matchId());
        if (match == null) {
            error(session, "NO_MATCH", "Match not found");
            return;
        }
        String playerId = Tokens.verify(secret, hello.token(), hello.matchId());
        if (playerId == null || !match.hasPlayer(playerId)) {
            error(session, "BAD_TOKEN", "Invalid token");
            return;
        }
        conns.put(session.getId(), new Conn(match, playerId));
        match.attach(playerId, session);
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        Conn conn = conns.remove(session.getId());
        if (conn != null)
            conn.match().detach(conn.playerId(), session);
    }

    private static void error(WebSocketSession session, String code, String message) {
        try {
            synchronized (session) {
                if (session.isOpen())
                    session.sendMessage(new TextMessage(Json.pack(MessageType.ERROR, new Msg.Error(code, message))));
            }
        } catch (IOException ignored) {
            // the client is gone
        }
    }
}
