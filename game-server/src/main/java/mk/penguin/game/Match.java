package mk.penguin.game;

import mk.penguin.common.Api;
import mk.penguin.common.Json;
import mk.penguin.common.MessageType;
import mk.penguin.common.Msg;
import mk.penguin.common.Rules;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** One match: created by the lobby with its players, joined with a token, ends after the results. */
final class Match {
    private static final String[] BOT_NAMES = { "Pingu", "Frost", "Snowy", "Brr", "Noko", "Tux", "Icy" };
    private static final long CONNECT_TICKS = Rules.CONNECT_MS / Rules.TICK_MS;
    private static final long COUNTDOWN_TICKS = Rules.COUNTDOWN_MS / Rules.TICK_MS;
    private static final long MAX_MATCH_TICKS = (Rules.MATCH_MS + Rules.SUDDEN_DEATH_MS + 10_000) / Rules.TICK_MS;
    private static final long RESULTS_TICKS = Rules.RESULTS_MS / Rules.TICK_MS;

    enum Phase {
        WAITING, COUNTDOWN, RUNNING, FINISHED
    }

    final String id;
    private final Map<String, Player> players = new ConcurrentHashMap<>();
    private final Map<String, WebSocketSession> sessions = new ConcurrentHashMap<>(); // by playerId
    private double iceRadius = Rules.ICE_START;
    private final Collisions collisions = new Collisions();
    private Phase phase = Phase.WAITING;
    private long phaseTicks;
    private long runTicks;
    private int lastCountdown;
    private int shrinkIdx;
    private final Holes holes = new Holes();
    private final Bots bots = new Bots();
    private int botSeq;
    private boolean over;
    private long startedAt;
    private Api.ResultReq result;

    Match(String id, List<Api.MatchPlayerRef> humans) {
        this.id = id;
        int slot = 0;
        for (var h : humans) {
            if (slot < Rules.MAX_PLAYERS)
                addPlayer(h.playerId(), h.name(), slot++);
        }
        addBots();
    }

    boolean hasPlayer(String playerId) {
        Player p = players.get(playerId);
        return p != null && !p.bot;
    }

    boolean isOver() {
        return over;
    }

    /** The result for stats, once: after the match finished (not when it was abandoned). */
    synchronized Api.ResultReq takeResult() {
        var r = result;
        result = null;
        return r;
    }

    /** A player arrived with a valid token. A second connection with the same token replaces the first. */
    synchronized void attach(String playerId, WebSocketSession session) {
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
        if (player != null && !player.bot && player.alive)
            player.input = input;
    }

    synchronized void tick() {
        if (over)
            return;
        phaseTicks++;
        if (phase != Phase.WAITING && sessions.isEmpty()) {
            // nobody is connected any more: play the rest out instantly (so the result is still saved), then end
            while (phase == Phase.RUNNING)
                runRound();
            end();
            return;
        }
        switch (phase) {
            case WAITING -> {
                if (allConnected() || phaseTicks >= CONNECT_TICKS)
                    startCountdown();
            }
            case COUNTDOWN -> countdown();
            case RUNNING -> runRound();
            case FINISHED -> {
                if (phaseTicks >= RESULTS_TICKS) {
                    end();
                    return;
                }
            }
        }
        broadcastState();
    }

    private void startCountdown() {
        phase = Phase.COUNTDOWN;
        phaseTicks = 0;
        lastCountdown = Integer.MAX_VALUE;
        countdown();
    }

    private void countdown() {
        long ticksLeft = Math.max(0, COUNTDOWN_TICKS - phaseTicks);
        int secondsLeft = (int) Math.ceil(ticksLeft * Rules.TICK_MS / 1000.0);
        if (secondsLeft < lastCountdown) {
            lastCountdown = secondsLeft;
            broadcast(Json.pack(MessageType.COUNTDOWN, new Msg.Countdown(secondsLeft)));
        }
        if (ticksLeft == 0) {
            phase = Phase.RUNNING;
            phaseTicks = 0;
            runTicks = 0;
            startedAt = System.currentTimeMillis();
            for (Player p : players.values()) {
                if (!p.bot && !sessions.containsKey(p.id))
                    eliminate(p, "left"); // never connected (or left before GO!)
            }
        }
    }

    private void runRound() {
        runTicks++;
        bots.think(players.values(), holes.holeStates(), holes.crackStates(runTicks), iceRadius, runTicks);
        for (Player p : players.values()) {
            if (!p.alive)
                continue;
            p.step();
            if (p.justDashed) {
                p.justDashed = false;
                broadcast(Json.pack(MessageType.DASH, new Msg.Dash(p.id, round(p.x), round(p.y))));
            }
        }
        var hits = collisions.resolve(new ArrayList<>(players.values()), runTicks);
        updateIce();
        holes.update(runTicks, iceRadius);
        resolveFalls();
        for (Msg.Collision hit : hits)
            broadcast(Json.pack(MessageType.COLLISION, hit));
        if (aliveCount() <= 1 || runTicks >= MAX_MATCH_TICKS)
            finish();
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

    private void resolveFalls() {
        for (Player p : players.values()) {
            if (!p.alive)
                continue;
            if (holes.isOverHole(p))
                eliminate(p, "hole");
            else if (p.isOffIce(iceRadius))
                eliminate(p, "edge");
        }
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
        broadcast(Json.pack(MessageType.PLAYER_FELL,
                new Msg.PlayerFell(p.id, pushed ? pusher.id : null, p.place, reason)));
    }

    private static double round(double v) {
        return Math.round(v * 10) / 10.0;
    }

    private void finish() {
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
        result = new Api.ResultReq(id, startedAt, System.currentTimeMillis(), winnerId, ranking);
        phase = Phase.FINISHED;
        phaseTicks = 0;
        broadcastState();
        broadcast(Json.pack(MessageType.GAME_OVER, new Msg.GameOver(winnerId, ranking)));
    }

    /** After the results: close the connections; MatchManager then forgets the match. */
    private void end() {
        over = true;
        sessions.values().forEach(s -> close(s, CloseStatus.NORMAL.withReason("match over")));
        sessions.clear();
    }

    private Player addPlayer(String id, String name, int slot) {
        double angle = 2 * Math.PI * slot / Rules.COLORS.length;
        double r = Rules.ICE_START * Rules.SPAWN_RING;
        Player p = new Player(id, name, Rules.COLORS[slot], Math.cos(angle) * r, Math.sin(angle) * r);
        players.put(id, p);
        return p;
    }

    private void addBots() {
        while (players.size() < Rules.MAX_PLAYERS) {
            int slot = freeSlot();
            String id = "bot-" + (++botSeq);
            addPlayer(id, BOT_NAMES[botSeq % BOT_NAMES.length], slot).bot = true;
        }
    }

    private boolean allConnected() {
        return players.values().stream().allMatch(p -> p.bot || sessions.containsKey(p.id));
    }

    private int aliveCount() {
        return (int) players.values().stream().filter(p -> p.alive).count();
    }

    private int freeSlot() {
        var used = players.values().stream().map(p -> p.color).toList();
        for (int i = 0; i < Rules.COLORS.length; i++) {
            if (!used.contains(Rules.COLORS[i]))
                return i;
        }
        return -1;
    }

    private List<Msg.PlayerInfo> infos() {
        return players.values().stream().map(Player::toInfo).toList();
    }

    private void broadcastPlayers() {
        broadcast(Json.pack(MessageType.PLAYERS, new Msg.Players(infos())));
    }

    private void broadcastState() {
        var states = players.values().stream().map(Player::toState).toList();
        long timeLeft = Math.max(0, Rules.MATCH_MS - runTicks * Rules.TICK_MS);
        double radius = Math.round(iceRadius * 10) / 10.0;
        var state = new Msg.State(phase.name(), radius, timeLeft, nextShrinkInMs(), states,
                holes.holeStates(), holes.crackStates(runTicks));
        broadcast(Json.pack(MessageType.STATE, state));
    }

    private void broadcast(String json) {
        sessions.forEach((playerId, s) -> send(playerId, s, json));
    }

    private void send(String playerId, WebSocketSession session, String json) {
        try {
            synchronized (session) {
                if (session.isOpen())
                    session.sendMessage(new TextMessage(json));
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