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
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class Game {
    private static final int MAX_NAME = 12;
    private static final String[] BOT_NAMES = { "Pingu", "Frost", "Snowy", "Brr", "Noko", "Tux", "Icy" };
    private static final long BOT_WAIT_TICKS = Rules.BOT_WAIT_MS / Rules.TICK_MS;
    private static final long COUNTDOWN_TICKS = Rules.COUNTDOWN_MS / Rules.TICK_MS;
    private static final long MAX_MATCH_TICKS = (Rules.MATCH_MS + Rules.SUDDEN_DEATH_MS + 10_000) / Rules.TICK_MS;
    private static final long RESULTS_TICKS = Rules.RESULTS_MS / Rules.TICK_MS;

    enum Phase {
        WAITING, COUNTDOWN, RUNNING, FINISHED
    }

    private final Map<String, Player> players = new ConcurrentHashMap<>();
    private final Map<String, WebSocketSession> sessions = new ConcurrentHashMap<>();
    private final Map<String, String> names = new LinkedHashMap<>();
    private double iceRadius = Rules.ICE_START;
    private Collisions collisions = new Collisions();
    private Phase phase = Phase.WAITING;
    private long phaseTicks;
    private long runTicks;
    private int lastCountdown;
    private int shrinkIdx;
    private Holes holes = new Holes();
    private final Bots bots = new Bots();
    private int botSeq;

    synchronized void join(WebSocketSession session) {
        if (sessions.size() >= Rules.COLORS.length) {
            close(session, CloseStatus.POLICY_VIOLATION.withReason("game is full"));
            return;
        }
        String id = session.getId();
        names.put(id, nameFrom(session, "Penguin " + (names.size() + 1)));
        sessions.put(id, session);
        send(session, Json.pack(MessageType.WELCOME, new Msg.Welcome(id, iceRadius)));
        if (phase == Phase.WAITING || phase == Phase.COUNTDOWN) {
            if (players.size() >= Rules.MAX_PLAYERS)
                removeOneBot();
            addPlayer(id, names.get(id), freeSlot());
            broadcastPlayers();
        } else {
            send(session, Json.pack(MessageType.PLAYERS, new Msg.Players(infos())));
        }
    }

    synchronized void leave(WebSocketSession session) {
        String id = session.getId();
        if (sessions.remove(id) == null)
            return;
        names.remove(id);
        Player player = players.get(id);
        if (player == null)
            return;
        if (phase == Phase.RUNNING) {
            if (player.alive)
                eliminate(player, "left");
            return;
        }
        if (phase == Phase.FINISHED)
            return;
        players.remove(id);
        if (phase == Phase.COUNTDOWN) {
            if (humanCount() == 0) {
                players.values().removeIf(p -> p.bot);
                phase = Phase.WAITING;
                phaseTicks = 0;
            } else {
                addBots();
            }
        }
        broadcastPlayers();
    }

    void input(WebSocketSession session, Msg.Input input) {
        Player player = players.get(session.getId());
        if (player != null && player.alive)
            player.input = input;
    }

    @Scheduled(fixedRate = 50)
    synchronized void tick() {
        phaseTicks++;
        switch (phase) {
            case WAITING -> {
                int humans = humanCount();
                if (humans == 0)
                    phaseTicks = 0; // the bot timer starts when the first person arrives
                if (humans >= Rules.MIN_PLAYERS || (humans >= 1 && phaseTicks >= BOT_WAIT_TICKS))
                    startCountdown();
            }
            case COUNTDOWN -> countdown();
            case RUNNING -> runRound();
            case FINISHED -> {
                if (phaseTicks >= RESULTS_TICKS)
                    newRound();
            }
        }
        broadcastState();
    }

    private void startCountdown() {
        addBots();
        broadcastPlayers();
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
        phase = Phase.FINISHED;
        phaseTicks = 0;
        broadcastState();
        broadcast(Json.pack(MessageType.GAME_OVER, new Msg.GameOver(winnerId, ranking)));
    }

    private void newRound() {
        players.clear();
        collisions = new Collisions();
        iceRadius = Rules.ICE_START;
        shrinkIdx = 0;
        holes = new Holes();
        int slot = 0;
        for (String id : names.keySet())
            addPlayer(id, names.get(id), slot++);
        phase = Phase.WAITING;
        phaseTicks = BOT_WAIT_TICKS;
        runTicks = 0;
        broadcastPlayers();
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

    private void removeOneBot() {
        players.values().stream().filter(p -> p.bot).reduce((a, b) -> b)
                .ifPresent(b -> players.remove(b.id));
    }

    private int humanCount() {
        return (int) players.values().stream().filter(p -> !p.bot).count();
    }

    private long botsInMs() {
        if (phase != Phase.WAITING || humanCount() != 1)
            return 0;
        return Math.max(0, (BOT_WAIT_TICKS - phaseTicks) * Rules.TICK_MS);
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
        var state = new Msg.State(phase.name(), radius, timeLeft, nextShrinkInMs(), botsInMs(), states,
                holes.holeStates(), holes.crackStates(runTicks));
        broadcast(Json.pack(MessageType.STATE, state));
    }

    private void broadcast(String json) {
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