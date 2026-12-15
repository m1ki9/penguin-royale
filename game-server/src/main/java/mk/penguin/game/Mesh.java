package mk.penguin.game;

import mk.penguin.common.Api;
import mk.penguin.common.Json;
import mk.penguin.common.Tokens;
import mk.penguin.common.Wire;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Lazy;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class Mesh extends TextWebSocketHandler {
    private static final Logger log = LoggerFactory.getLogger(Mesh.class);

    private static final class Link {
        final ConcurrentWebSocketSessionDecorator out;
        volatile long lastSeen = System.currentTimeMillis();
        volatile boolean up = true;

        Link(WebSocketSession s) {
            this.out = new ConcurrentWebSocketSessionDecorator(s, 1000, 512 * 1024);
        }
    }

    private final Map<String, Link> links = new ConcurrentHashMap<>();
    private final Set<String> dialing = ConcurrentHashMap.newKeySet();
    private final StandardWebSocketClient client = new StandardWebSocketClient();
    private final MatchManager manager;
    private final String serverId;
    private final String secret;

    Mesh(@Lazy MatchManager manager, @Value("${game.server-id}") String serverId, @Value("${game.secret}") String secret) {
        this.manager = manager;
        this.serverId = serverId;
        this.secret = secret;
    }

    public List<String> liveIds() {
        long now = System.currentTimeMillis();
        var ids = new ArrayList<String>();
        ids.add(serverId);
        links.forEach((id, l) -> {
            if (l.up && now - l.lastSeen < Wire.PEER_TIMEOUT_MS)
                ids.add(id);
        });
        ids.sort(String::compareTo);
        return ids;
    }

    public List<Api.PeerView> peers() {
        long now = System.currentTimeMillis();
        return links.entrySet().stream().sorted(Map.Entry.comparingByKey())
                .map(e -> new Api.PeerView(e.getKey(), e.getValue().up && now - e.getValue().lastSeen < Wire.PEER_TIMEOUT_MS))
                .toList();
    }

    public void send(String nodeId, Wire.Peer msg) {
        Link l = links.get(nodeId);
        if (l == null || !l.up)
            return;
        try {
            l.out.sendMessage(new TextMessage(Json.MAPPER.writeValueAsString(msg)));
        } catch (Exception e) {
            log.debug("mesh send to {} failed: {}", nodeId, e.getMessage());
        }
    }

    public void connect(List<Api.NodeRef> nodes) {
        for (var n : nodes) {
            if (n.serverId().compareTo(serverId) > 0)
                dial(n);
        }
    }

    private void dial(Api.NodeRef n) {
        Link l = links.get(n.serverId());
        if (l != null && l.up || !dialing.add(n.serverId()))
            return;
        String url = n.url().replaceFirst("^http", "ws") + "/mesh";
        client.execute(this, url).whenComplete((session, err) -> {
            dialing.remove(n.serverId());
            if (err != null) {
                log.debug("dial {} failed: {}", url, err.getMessage());
                return;
            }
            session.getAttributes().put("peerId", n.serverId());
            hello(session);
        });
    }

    private void hello(WebSocketSession s) {
        try {
            var msg = new Wire.Peer("hello", null, serverId, Tokens.meshProof(secret, serverId), null, null, null);
            s.sendMessage(new TextMessage(Json.MAPPER.writeValueAsString(msg)));
        } catch (Exception e) {
            log.debug("hello failed: {}", e.getMessage());
        }
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        Wire.Peer m;
        try {
            m = Json.MAPPER.readValue(message.getPayload(), Wire.Peer.class);
        } catch (Exception e) {
            return;
        }
        if ("hello".equals(m.t())) {
            onHello(session, m);
            return;
        }
        String from = (String) session.getAttributes().get("peerId");
        Link l = from == null ? null : links.get(from);
        if (l == null)
            return;
        l.lastSeen = System.currentTimeMillis();
        Match match = manager.get(m.m());
        if (match == null)
            return;
        if ("state".equals(m.t()))
            match.onPeer(from, m.recs(), m.ev());
        else if ("push".equals(m.t()) && m.push() != null)
            match.onPush(m.push());
    }

    private void onHello(WebSocketSession session, Wire.Peer m) {
        if (m.n() == null || !Tokens.meshProof(secret, m.n()).equals(m.proof())) {
            closeQuietly(session);
            return;
        }
        boolean inbound = session.getAttributes().get("peerId") == null;
        session.getAttributes().put("peerId", m.n());
        Link old = links.put(m.n(), new Link(session));
        if (old != null)
            closeQuietly(old.out);
        if (old == null || !old.up)
            log.info("mesh link up with {}", m.n());
        if (inbound)
            hello(session);
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        String id = (String) session.getAttributes().get("peerId");
        Link l = id == null ? null : links.get(id);
        if (l != null && l.up && session.getId().equals(l.out.getId())) {
            l.up = false;
            log.warn("mesh link down with {}", id);
        }
    }

    @Scheduled(fixedRate = 500)
    void checkPeers() {
        var ping = Wire.Peer.of("ping", null, serverId);
        long now = System.currentTimeMillis();
        links.forEach((id, l) -> {
            if (!l.up)
                return;
            if (now - l.lastSeen > Wire.PEER_TIMEOUT_MS) {
                l.up = false;
                closeQuietly(l.out);
                log.warn("mesh link to {} timed out", id);
                return;
            }
            send(id, ping);
        });
    }

    private static void closeQuietly(WebSocketSession s) {
        try {
            s.close();
        } catch (Exception ignored) {
        }
    }
}
