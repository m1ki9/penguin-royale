package mk.penguin.game;

import mk.penguin.common.Envelope;
import mk.penguin.common.Json;
import mk.penguin.common.MessageType;
import mk.penguin.common.Msg;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

@Component
public class GameHandler extends TextWebSocketHandler {
    private final Game game;

    GameHandler(Game game) {
        this.game = game;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        game.join(session);
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        Envelope env;
        try {
            env = Json.unpack(message.getPayload());
        } catch (IllegalArgumentException e) {
            return;
        }
        if (env.type() == MessageType.INPUT) game.input(session, Json.data(env, Msg.Input.class));
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        game.leave(session);
    }
}
