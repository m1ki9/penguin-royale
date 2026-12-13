package mk.penguin.game;

import mk.penguin.common.Api;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Holds the matches on this server and ticks them all. */
@Component
public class MatchManager {
    private static final Logger log = LoggerFactory.getLogger(MatchManager.class);

    private final Map<String, Match> matches = new ConcurrentHashMap<>();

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
            if (m.isOver()) {
                matches.remove(m.id);
                log.info("match {} ended, active={}", m.id, matches.size());
            }
        }
    }
}
