package mk.penguin.lobby;

import mk.penguin.common.Envelope;
import mk.penguin.common.Json;
import mk.penguin.common.MessageType;
import mk.penguin.common.Msg;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

/** WebSocket /ws/lobby: JOIN_QUEUE / LEAVE_QUEUE. */
@Component
public class LobbyHandler extends TextWebSocketHandler {
    private static final int MIN_NAME = 3;
    private static final int MAX_NAME = 16;
    /** The browser's own id (kept in localStorage), so the same player adds up on the leaderboard. */
    private static final Pattern CLIENT_ID = Pattern.compile("[A-Za-z0-9_-]{8,40}");

    private final Matchmaker matchmaker;

    LobbyHandler(Matchmaker matchmaker) {
        this.matchmaker = matchmaker;
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        Envelope env;
        try {
            env = Json.unpack(message.getPayload());
        } catch (IllegalArgumentException e) {
            Matchmaker.send(session, MessageType.ERROR, new Msg.Error("BAD_MESSAGE", "Invalid message"));
            return;
        }
        switch (env.type()) {
            case JOIN_QUEUE -> join(session, env);
            case LEAVE_QUEUE -> matchmaker.leave(session.getId());
            default -> Matchmaker.send(session, MessageType.ERROR, new Msg.Error("UNEXPECTED_TYPE", env.type().name()));
        }
    }

    private void join(WebSocketSession session, Envelope env) {
        Msg.JoinQueue req;
        try {
            req = Json.data(env, Msg.JoinQueue.class);
        } catch (IllegalArgumentException e) {
            req = null;
        }
        String name = req == null || req.name() == null ? "" : req.name().strip();
        if (name.length() < MIN_NAME || name.length() > MAX_NAME) {
            Matchmaker.send(session, MessageType.ERROR,
                    new Msg.Error("BAD_NAME", "Name must be " + MIN_NAME + "-" + MAX_NAME + " characters"));
            return;
        }
        String playerId = req.clientId() != null && CLIENT_ID.matcher(req.clientId()).matches()
                ? req.clientId() : UUID.randomUUID().toString();
        matchmaker.leave(session.getId()); // one place in the queue per connection
        var waiting = new Matchmaker.Waiting(playerId, name, session, System.currentTimeMillis());
        if (!req.solo() && !matchmaker.join(waiting)) {
            Matchmaker.send(session, MessageType.ERROR, new Msg.Error("ALREADY_QUEUED", "You are already in the queue in another tab"));
            return;
        }
        Matchmaker.send(session, MessageType.QUEUE_JOINED, new Msg.QueueJoined(playerId));
        if (req.solo()) // practice: skip the queue, play right away against bots
            matchmaker.createMatch(List.of(waiting));
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        matchmaker.leave(session.getId());
    }
}
