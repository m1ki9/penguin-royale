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
    private final long[] tickNanos = new long[100]; // the last 5 s of ticks
    private int tickCount;
    private long rateAt = System.nanoTime(), lastIn, lastOut;
    private volatile double inPerSec, outPerSec;
    private final ScheduledExecutorService statsSender = Executors.newSingleThreadScheduledExecutor();
    private final RestClient rest;
    private final String statsUrl;

    MatchManager(@Value("${stats.url}") String statsUrl) {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(1000);
        factory.setReadTimeout(3000);
        this.rest = RestClient.builder().requestFactory(factory).build();
        this.statsUrl = statsUrl;
    }

    Match create(Api.CreateMatchReq req) {
        var match = new Match(req.matchId(), req.players());
        if (matches.putIfAbsent(match.id, match) != null)
            return null;
        log.info("match {} created with {} player(s), active={}", match.id, req.players().size(), matches.size());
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
        if (t0 - rateAt >= 1_000_000_000L) { // once a second: messages per second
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
                connections, round(inPerSec), round(outPerSec), views);
    }

    private static double round(double v) {
        return Math.round(v * 100) / 100.0;
    }

    private void tickAll() {
        for (Match m : matches.values()) {
            m.tick();
            var result = m.takeResult();
            if (result != null)
                statsSender.execute(() -> sendResult(result, 0)); // never slow down the game loop
            if (m.isOver()) {
                matches.remove(m.id);
                log.info("match {} ended, active={}", m.id, matches.size());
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
            statsSender.schedule(() -> sendResult(result, attempt + 1), delay, TimeUnit.SECONDS);
        }
    }
}
