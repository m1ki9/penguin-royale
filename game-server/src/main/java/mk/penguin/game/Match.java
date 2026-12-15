package mk.penguin.game;

import mk.penguin.common.Api;
import mk.penguin.common.Json;
import mk.penguin.common.MessageType;
import mk.penguin.common.Msg;
import mk.penguin.common.Rules;
import mk.penguin.common.Wire;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

final class Match {
    private static final Logger log = LoggerFactory.getLogger(Match.class);
    private static final String[] BOT_NAMES = { "Pingu", "Frost", "Snowy", "Brr", "Noko", "Tux", "Icy" };
    private static final long MAX_MATCH_TICKS = (Rules.MATCH_MS + Rules.SUDDEN_DEATH_MS + 10_000) / Rules.TICK_MS;
    private static final long ABANDON_MS = 8_000;
    private static final long NODE_GRACE_MS = 5_000;
    private static final long BOT_ADOPT_MS = 800;
    private static final long ORPHAN_MS = 20_000;

    enum Phase {
        WAITING, COUNTDOWN, RUNNING, FINISHED
    }

    final String id;
    private final String self;
    private final Mesh mesh;
    private final List<String> nodes;
    private final long startAt;
    private final Map<String, Player> players = new ConcurrentHashMap<>();
    private final Map<String, WebSocketSession> sessions = new ConcurrentHashMap<>();
    private final Collisions collisions = new Collisions();
    private final Holes holes;
    private final Bots bots = new Bots();
    private final List<Wire.Ev> outbox = new ArrayList<>();
    private final Set<String> seen = ConcurrentHashMap.newKeySet();
    private final Map<String, Long> orphanSince = new HashMap<>();
    private final long createdAt = System.currentTimeMillis();
    private double iceRadius = Rules.ICE_START;
    private Phase phase = Phase.WAITING;
    private long runTicks;
    private int lastCountdown = Integer.MAX_VALUE;
    private int shrinkIdx;
    private boolean over;
    private long finishedAt;
    private long humanSeenAt = System.currentTimeMillis();
    private Api.ResultReq result;

    Match(Api.CreateMatchReq req, String self, Mesh mesh) {
        this.id = req.matchId();
        this.self = self;
        this.mesh = mesh;
        this.nodes = List.copyOf(req.nodes());
        this.startAt = req.startAt();
        this.holes = new Holes(id.hashCode());
        int slot = 0;
        for (var h : req.players()) {
            if (slot < Rules.MAX_PLAYERS)
                addPlayer(h.playerId(), h.name(), slot++, h.home());
        }
        for (int i = 1; slot < Rules.MAX_PLAYERS; i++, slot++)
            addPlayer("bot-" + i, BOT_NAMES[i % BOT_NAMES.length], slot, nodes.get(slot % nodes.size())).bot = true;
    }

    synchronized boolean canJoin(String playerId) {
        Player p = players.get(playerId);
        return p != null && !p.bot && (p.local || !liveNodes(System.currentTimeMillis()).contains(p.home));
    }

    boolean isOver() {
        return over;
    }

    synchronized Api.MatchView view() {
        var list = players.values().stream()
                .map(p -> new Api.PlayerView(p.name, p.bot, p.alive, p.bot || isConnected(p), p.home))
                .toList();
        long timeLeft = Math.max(0, Rules.MATCH_MS - runTicks * Rules.TICK_MS);
        return new Api.MatchView(id, phase.name(), timeLeft, Math.round(iceRadius), list);
    }

    synchronized int connections() {
        return sessions.size();
    }

    synchronized Api.ResultReq takeResult() {
        var r = result;
        result = null;
        return r;
    }

    synchronized void attach(String playerId, WebSocketSession session) {
        Player p = players.get(playerId);
        if (!p.local)
            adopt(p);
        WebSocketSession old = sessions.put(playerId, session);
        if (old != null && old != session)
            close(old, CloseStatus.NORMAL.withReason("connected again"));
        send(playerId, session, Json.pack(MessageType.WELCOME, new Msg.Welcome(playerId, iceRadius)));
        send(playerId, session, Json.pack(MessageType.PLAYERS, new Msg.Players(infos())));
    }

    synchronized void detach(String playerId, WebSocketSession session) {
        if (!sessions.remove(playerId, session))
            return;
        Player p = players.get(playerId);
        if (phase == Phase.RUNNING && p.alive)
            eliminate(p, "left");
    }

    void input(String playerId, Msg.Input input) {
        Player player = players.get(playerId);
        if (player != null && player.local && !player.bot && player.alive)
            player.offer(input);
    }

    synchronized void tick() {
        if (over)
            return;
        long now = System.currentTimeMillis();
        switch (phase) {
            case WAITING -> {
                if (now >= startAt - Rules.COUNTDOWN_MS)
                    phase = Phase.COUNTDOWN;
            }
            case COUNTDOWN -> countdown(now);
            case RUNNING -> {
                long target = Math.min((now - startAt) / Rules.TICK_MS, MAX_MATCH_TICKS);
                while (phase == Phase.RUNNING && runTicks < target)
                    runRound();
            }
            case FINISHED -> {
                if (now - finishedAt >= Rules.RESULTS_MS) {
                    end();
                    return;
                }
            }
        }
        if (phase != Phase.FINISHED) {
            checkNodes(now);
            if (checkAbandoned(now))
                return;
        }
        sendToPeers();
        broadcastState();
    }

    private List<String> liveNodes(long now) {
        var up = mesh.liveIds();
        return nodes.stream()
                .filter(n -> n.equals(self) || up.contains(n) || !seen.contains(n) && now - createdAt < NODE_GRACE_MS)
                .toList();
    }

    private void checkNodes(long now) {
        var live = liveNodes(now);
        for (Player p : players.values()) {
            if (p.local)
                continue;
            if (live.contains(p.home)) {
                orphanSince.remove(p.id);
                continue;
            }
            p.connected = false;
            long since = orphanSince.computeIfAbsent(p.id, k -> now);
            if (!self.equals(Wire.ownerOf(p.id, live)))
                continue;
            if (p.bot && now - since >= BOT_ADOPT_MS) {
                adopt(p);
            } else if (!p.bot && now - since >= ORPHAN_MS) {
                adopt(p);
                if (phase == Phase.RUNNING && p.alive)
                    eliminate(p, "left");
            }
        }
    }

    private void adopt(Player p) {
        log.info("{}: match {} took over {} from {}", self, id.substring(0, 8), p.name, p.home);
        orphanSince.remove(p.id);
        p.home = self;
        p.local = true;
        p.clearInputs();
    }

    private boolean checkAbandoned(long now) {
        if (players.values().stream().anyMatch(p -> !p.bot && isConnected(p)))
            humanSeenAt = now;
        if (now - humanSeenAt < ABANDON_MS)
            return false;
        if (phase == Phase.RUNNING)
            finish();
        end();
        return true;
    }

    private void countdown(long now) {
        int secondsLeft = (int) Math.max(0, Math.ceil((startAt - now) / 1000.0));
        if (secondsLeft < lastCountdown) {
            lastCountdown = secondsLeft;
            broadcast(Json.pack(MessageType.COUNTDOWN, new Msg.Countdown(secondsLeft)));
        }
        if (now >= startAt) {
            phase = Phase.RUNNING;
            runTicks = 0;
            for (Player p : players.values()) {
                if (p.local && !p.bot && !sessions.containsKey(p.id))
                    eliminate(p, "left");
            }
        }
    }

    private void runRound() {
        runTicks++;
        bots.think(players.values(), holes.holeStates(), holes.crackStates(runTicks), iceRadius, runTicks);
        var mine = players.values().stream().filter(p -> p.local).toList();
        for (Player p : mine) {
            if (!p.alive)
                continue;
            p.step();
            if (p.justDashed) {
                p.justDashed = false;
                emit(MessageType.DASH, new Msg.Dash(p.id, round(p.x), round(p.y)));
            }
        }
        var alive = players.values().stream().filter(p -> p.alive).toList();
        var before = new HashMap<String, double[]>();
        for (Player p : alive) {
            if (!p.local)
                before.put(p.id, new double[] { p.x, p.y, p.vx, p.vy });
        }
        var hits = collisions.resolve(new ArrayList<>(alive), runTicks, this::handles);
        for (Msg.Collision hit : hits) {
            pushRemote(hit.pusherId(), before, null);
            pushRemote(hit.victimId(), before, hit.pusherId());
        }
        updateIce();
        holes.update(runTicks, iceRadius);
        for (Player p : mine) {
            if (!p.alive)
                continue;
            if (holes.isOverHole(p))
                eliminate(p, "hole");
            else if (p.isOffIce(iceRadius))
                eliminate(p, "edge");
        }
        for (Msg.Collision hit : hits)
            emit(MessageType.COLLISION, hit);
        if (aliveCount() <= 1 || runTicks >= MAX_MATCH_TICKS)
            finish();
    }

    private boolean handles(Player a, Player b) {
        if (a.local && b.local)
            return true;
        if (!a.local && !b.local)
            return false;
        String key = a.id.compareTo(b.id) < 0 ? a.id + "|" + b.id : b.id + "|" + a.id;
        return self.equals(Wire.ownerOf(key, List.of(a.home, b.home)));
    }

    private void pushRemote(String playerId, Map<String, double[]> before, String by) {
        Player p = players.get(playerId);
        double[] was = before.get(playerId);
        if (p == null || p.local || was == null)
            return;
        mesh.send(p.home, new Wire.Peer("push", id, self, null, null, null,
                new Wire.Push(p.id, p.x - was[0], p.y - was[1], p.vx - was[2], p.vy - was[3], by)));
    }

    synchronized void onPush(Wire.Push push) {
        Player p = players.get(push.tg());
        if (over || phase != Phase.RUNNING || p == null || !p.local || !p.alive)
            return;
        p.x += push.dx();
        p.y += push.dy();
        p.vx += push.dvx();
        p.vy += push.dvy();
        if (push.by() != null) {
            p.lastHitBy = push.by();
            p.lastHitTick = runTicks;
        }
    }

    synchronized void onPeer(String from, List<Wire.Rec> recs, List<Wire.Ev> events) {
        if (over)
            return;
        seen.add(from);
        if (events != null) {
            for (Wire.Ev e : events)
                applyEvent(e);
        }
        if (recs != null) {
            for (Wire.Rec r : recs) {
                Player p = players.get(r.id());
                if (p == null || p.local)
                    continue;
                p.home = from;
                p.x = r.x();
                p.y = r.y();
                p.vx = r.vx();
                p.vy = r.vy();
                p.charge = r.ch();
                p.dashCd = r.cd();
                p.connected = r.c();
                if (!r.alive())
                    p.alive = false;
            }
        }
        if (phase == Phase.RUNNING && aliveCount() <= 1)
            finish();
    }

    private void applyEvent(Wire.Ev e) {
        MessageType type = MessageType.valueOf(e.type());
        if (type == MessageType.PLAYER_FELL) {
            var fell = Json.MAPPER.convertValue(e.data(), Msg.PlayerFell.class);
            Player p = players.get(fell.playerId());
            if (p != null && !p.local) {
                p.alive = false;
                p.place = fell.place();
                p.survivedMs = e.tick() * Rules.TICK_MS;
            }
            Player pusher = fell.pushedBy() == null ? null : players.get(fell.pushedBy());
            if (pusher != null)
                pusher.pushes++;
        }
        broadcast(Json.pack(type, e.data()));
    }

    private void emit(MessageType type, Object data) {
        broadcast(Json.pack(type, data));
        outbox.add(new Wire.Ev(type.name(), data, runTicks));
    }

    private void sendToPeers() {
        var recs = players.values().stream().filter(p -> p.local)
                .map(p -> new Wire.Rec(p.id, round(p.x), round(p.y), round(p.vx), round(p.vy), p.alive,
                        p.charge, p.dashCd, sessions.containsKey(p.id)))
                .toList();
        var msg = new Wire.Peer("state", id, self, null, recs, outbox.isEmpty() ? null : List.copyOf(outbox), null);
        outbox.clear();
        for (String node : nodes) {
            if (!node.equals(self))
                mesh.send(node, msg);
        }
    }

    private boolean isConnected(Player p) {
        return p.local ? sessions.containsKey(p.id) : p.connected;
    }

    private void updateIce() {
        long t = runTicks * Rules.TICK_MS;
        if (shrinkIdx < Rules.SHRINK_AT_MS.length) {
            long at = Rules.SHRINK_AT_MS[shrinkIdx];
            double newRadius = Rules.SHRINK_RADIUS[shrinkIdx];
            if (t == at - Rules.SHRINK_WARN_MS)
                broadcast(Json.pack(MessageType.ICE_SHRINK_WARNING,
                        new Msg.IceShrinkWarning(newRadius, Rules.SHRINK_WARN_MS)));
            if (t >= at) {
                iceRadius = newRadius;
                shrinkIdx++;
                broadcast(Json.pack(MessageType.ICE_SHRINK, new Msg.IceShrink(newRadius)));
            }
        } else if (t > Rules.MATCH_MS) {
            double melted = Math.min(1.0, (double) (t - Rules.MATCH_MS) / Rules.SUDDEN_DEATH_MS);
            iceRadius = Rules.ICE_MIN * (1 - melted);
        }
    }

    private long nextShrinkInMs() {
        if (phase != Phase.RUNNING)
            return 0;
        long t = runTicks * Rules.TICK_MS;
        long next = shrinkIdx < Rules.SHRINK_AT_MS.length ? Rules.SHRINK_AT_MS[shrinkIdx] : Rules.MATCH_MS;
        return Math.max(0, next - t);
    }

    private void eliminate(Player p, String reason) {
        p.place = aliveCount();
        p.alive = false;
        p.vx = 0;
        p.vy = 0;
        p.survivedMs = runTicks * Rules.TICK_MS;
        Player pusher = p.lastHitBy == null ? null : players.get(p.lastHitBy);
        boolean pushed = pusher != null && !reason.equals("left")
                && runTicks - p.lastHitTick <= Rules.PUSH_CREDIT_TICKS;
        if (pushed)
            pusher.pushes++;
        emit(MessageType.PLAYER_FELL, new Msg.PlayerFell(p.id, pushed ? pusher.id : null, p.place, reason));
    }

    private static double round(double v) {
        return Math.round(v * 10) / 10.0;
    }

    private void finish() {
        if (phase == Phase.FINISHED)
            return;
        long t = runTicks * Rules.TICK_MS;
        players.values().stream().filter(p -> p.alive).forEach(p -> p.survivedMs = t);
        var order = players.values().stream()
                .sorted(Comparator.<Player>comparingInt(p -> p.alive ? 0 : 1)
                        .thenComparing(Comparator.comparingLong((Player p) -> p.survivedMs).reversed())
                        .thenComparingInt(p -> p.place)
                        .thenComparing(p -> p.id))
                .toList();
        var ranking = new ArrayList<Msg.RankEntry>();
        for (int i = 0; i < order.size(); i++) {
            Player p = order.get(i);
            p.place = i + 1;
            ranking.add(new Msg.RankEntry(p.id, p.name, p.place, p.pushes, p.survivedMs, p.bot));
        }
        String winnerId = aliveCount() == 1 ? order.get(0).id : null;
        if (isLeader())
            result = new Api.ResultReq(id, startAt, System.currentTimeMillis(), winnerId, ranking);
        phase = Phase.FINISHED;
        finishedAt = System.currentTimeMillis();
        sendToPeers();
        broadcastState();
        broadcast(Json.pack(MessageType.GAME_OVER, new Msg.GameOver(winnerId, ranking)));
    }

    private boolean isLeader() {
        var live = mesh.liveIds();
        return nodes.stream().filter(live::contains).sorted().findFirst().map(self::equals).orElse(true);
    }

    private void end() {
        over = true;
        sessions.values().forEach(s -> close(s, CloseStatus.NORMAL.withReason("match over")));
        sessions.clear();
    }

    private Player addPlayer(String id, String name, int slot, String home) {
        double angle = 2 * Math.PI * slot / Rules.COLORS.length;
        double r = Rules.ICE_START * Rules.SPAWN_RING;
        Player p = new Player(id, name, Rules.COLORS[slot], Math.cos(angle) * r, Math.sin(angle) * r);
        p.home = home;
        p.local = self.equals(home);
        players.put(id, p);
        return p;
    }

    private int aliveCount() {
        return (int) players.values().stream().filter(p -> p.alive).count();
    }

    private List<Msg.PlayerInfo> infos() {
        return players.values().stream().map(Player::toInfo).toList();
    }

    private void broadcastState() {
        var states = players.values().stream().map(Player::toState).toList();
        long timeLeft = Math.max(0, Rules.MATCH_MS - runTicks * Rules.TICK_MS);
        double radius = Math.round(iceRadius * 10) / 10.0;
        var holeStates = holes.holeStates();
        var crackStates = holes.crackStates(runTicks);
        sessions.forEach((playerId, s) -> {
            Player p = players.get(playerId);
            var state = new Msg.State(phase.name(), radius, timeLeft, nextShrinkInMs(), states, holeStates,
                    crackStates, p.local ? p.toYou() : null);
            send(playerId, s, Json.pack(MessageType.STATE, state));
        });
    }

    private void broadcast(String json) {
        sessions.forEach((playerId, s) -> send(playerId, s, json));
    }

    private void send(String playerId, WebSocketSession session, String json) {
        try {
            synchronized (session) {
                if (session.isOpen()) {
                    session.sendMessage(new TextMessage(json));
                    Traffic.OUT.increment();
                }
            }
        } catch (IOException e) {
            detach(playerId, session);
        }
    }

    private static void close(WebSocketSession session, CloseStatus status) {
        try {
            session.close(status);
        } catch (IOException ignored) {
        }
    }
}
