package mk.penguin.lobby;

import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

@Component
public class GameProxy extends TextWebSocketHandler {
    private static final int SEND_TIME_LIMIT_MS = 5_000;
    private static final int BUFFER_LIMIT = 512 * 1024;

    private final ServerRegistry registry;
    private final StandardWebSocketClient client = new StandardWebSocketClient();
    private final Map<String, WebSocketSession> upstreams = new ConcurrentHashMap<>();

    GameProxy(ServerRegistry registry) {
        this.registry = registry;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession player) throws Exception {
        String path = player.getUri().getPath();
        var node = registry.get(path.substring(path.lastIndexOf('/') + 1));
        if (node == null) {
            player.close(CloseStatus.POLICY_VIOLATION.withReason("unknown game server"));
            return;
        }
        var toPlayer = new ConcurrentWebSocketSessionDecorator(player, SEND_TIME_LIMIT_MS, BUFFER_LIMIT);
        try {
            var upstream = client.execute(new TextWebSocketHandler() {
                @Override
                protected void handleTextMessage(WebSocketSession s, TextMessage m) throws Exception {
                    toPlayer.sendMessage(m);
                }

                @Override
                public void afterConnectionClosed(WebSocketSession s, CloseStatus status) throws Exception {
                    upstreams.remove(player.getId());
                    if (player.isOpen())
                        player.close(status);
                }
            }, node.url().replaceFirst("^http", "ws") + "/ws/game").get(5, TimeUnit.SECONDS);
            upstreams.put(player.getId(), new ConcurrentWebSocketSessionDecorator(upstream, SEND_TIME_LIMIT_MS, BUFFER_LIMIT));
        } catch (Exception e) {
            player.close(CloseStatus.SERVER_ERROR);
        }
    }

    @Override
    protected void handleTextMessage(WebSocketSession player, TextMessage message) throws Exception {
        WebSocketSession upstream = upstreams.get(player.getId());
        if (upstream != null && upstream.isOpen())
            upstream.sendMessage(message);
    }

    @Override
    public void afterConnectionClosed(WebSocketSession player, CloseStatus status) throws Exception {
        WebSocketSession upstream = upstreams.remove(player.getId());
        if (upstream != null && upstream.isOpen())
            upstream.close();
    }
}
