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

/** Holds the matches on this server, ticks them all, and sends finished results to stats. */
@Component
public class MatchManager {
    private static final Logger log = LoggerFactory.getLogger(MatchManager.class);
    private static final int MAX_RESULT_RETRIES = 5;

    private final Map<String, Match> matches = new ConcurrentHashMap<>();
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

    /** @return the new match, or null if one with this id already exists. */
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

    /** Retries with a growing pause (1, 2, 4, 8, 16 s). Stats ignores a matchId it already has, so retrying is safe. */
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
