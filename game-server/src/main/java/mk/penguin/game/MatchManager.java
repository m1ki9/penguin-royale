package mk.penguin.game;

import mk.penguin.common.Api;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

@Component
public class MatchManager {
    private static final Logger log = LoggerFactory.getLogger(MatchManager.class);
    private static final int MAX_RESULT_RETRIES = 5;

    private final Map<String, Match> matches = new ConcurrentHashMap<>();
    private final long startedAt = System.currentTimeMillis();
    private final long[] tickNanos = new long[100];
    private int tickCount;
    private long rateAt = System.nanoTime(), lastIn, lastOut;
    private volatile double inPerSec, outPerSec;
    private final ScheduledExecutorService background = Executors.newSingleThreadScheduledExecutor();
    private final RestClient rest;
    private final String serverId;
    private final String publicUrl;
    private final String lobbyUrl;
    private final String statsUrl;
    private final int capacity;
    private final Mesh mesh;

    MatchManager(Mesh mesh, @Value("${game.server-id}") String serverId,
            @Value("${game.public-http-url}") String publicUrl,
            @Value("${game.capacity}") int capacity,
            @Value("${lobby.url}") String lobbyUrl,
            @Value("${stats.url}") String statsUrl) {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(1000);
        factory.setReadTimeout(3000);
        this.rest = RestClient.builder().requestFactory(factory).build();
        this.serverId = serverId;
        this.publicUrl = publicUrl;
        this.capacity = capacity;
        this.lobbyUrl = lobbyUrl;
        this.statsUrl = statsUrl;
        this.mesh = mesh;
        background.scheduleAtFixedRate(this::heartbeat, 0, 1, TimeUnit.SECONDS);
    }

    String serverId() {
        return serverId;
    }

    boolean isFull() {
        return matches.size() >= capacity;
    }

    private void heartbeat() {
        try {
            var stats = stats();
            var res = rest.post().uri(lobbyUrl + "/internal/register")
                    .body(new Api.Heartbeat(serverId, publicUrl, matches.size(), capacity, stats.connections(), stats))
                    .retrieve().body(Api.RegisterRes.class);
            if (res != null)
                mesh.connect(res.nodes());
        } catch (Exception e) {
            log.debug("lobby unreachable: {}", e.getMessage());
        }
    }

    synchronized Match create(Api.CreateMatchReq req) {
        if (isFull())
            return null;
        var match = new Match(req, serverId, mesh);
        if (matches.putIfAbsent(match.id, match) != null)
            return null;
        log.info("{}: match {} created with {} player(s), active={}", serverId, match.id, req.players().size(), matches.size());
        return match;
    }

    Match get(String id) {
        return id == null ? null : matches.get(id);
    }

    @Scheduled(fixedRate = 50)
    void tick() {
        long t0 = System.nanoTime();
        tickAll();
        synchronized (tickNanos) {
            tickNanos[tickCount++ % tickNanos.length] = System.nanoTime() - t0;
        }
        if (t0 - rateAt >= 1_000_000_000L) {
            long in = Traffic.IN.sum(), out = Traffic.OUT.sum();
            double sec = (t0 - rateAt) / 1e9;
            inPerSec = (in - lastIn) / sec;
            outPerSec = (out - lastOut) / sec;
            lastIn = in;
            lastOut = out;
            rateAt = t0;
        }
    }

    Api.ServerStats stats() {
        double avg = 0, max = 0;
        synchronized (tickNanos) {
            int n = Math.min(tickCount, tickNanos.length);
            for (int i = 0; i < n; i++) {
                avg += tickNanos[i];
                max = Math.max(max, tickNanos[i]);
            }
            avg = n == 0 ? 0 : avg / n;
        }
        var views = matches.values().stream().map(Match::view).toList();
        int connections = matches.values().stream().mapToInt(Match::connections).sum();
        return new Api.ServerStats((System.currentTimeMillis() - startedAt) / 1000, round(avg / 1e6), round(max / 1e6),
                connections, round(inPerSec), round(outPerSec), mesh.peers(), views);
    }

    private static double round(double v) {
        return Math.round(v * 100) / 100.0;
    }

    private void tickAll() {
        for (Match m : matches.values()) {
            m.tick();
            var result = m.takeResult();
            if (result != null)
                background.execute(() -> sendResult(result, 0));
            if (m.isOver()) {
                matches.remove(m.id);
                log.info("{}: match {} ended, active={}", serverId, m.id, matches.size());
            }
        }
    }

    private void sendResult(Api.ResultReq result, int attempt) {
        try {
            rest.post().uri(statsUrl + "/internal/results").body(result).retrieve().toBodilessEntity();
            log.info("result of match {} saved", result.matchId());
        } catch (Exception e) {
            if (attempt >= MAX_RESULT_RETRIES) {
                log.warn("giving up on the result of match {}: {}", result.matchId(), e.getMessage());
                return;
            }
            long delay = 1L << attempt;
            log.warn("stats unavailable ({}), retry in {}s", e.getMessage(), delay);
            background.schedule(() -> sendResult(result, attempt + 1), delay, TimeUnit.SECONDS);
        }
    }
}
