package mk.penguin.lobby;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.net.URI;

/** Read-only pass-through to stats, so the page loads the leaderboard from its own address. */
@RestController
public class StatsProxy {
    private final RestClient rest;
    private final String statsUrl;

    StatsProxy(@Value("${lobby.stats-url}") String statsUrl) {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(1000);
        factory.setReadTimeout(3000);
        this.rest = RestClient.builder().requestFactory(factory).build();
        this.statsUrl = statsUrl;
    }

    @GetMapping("/api/**")
    ResponseEntity<byte[]> get(HttpServletRequest req) {
        String query = req.getQueryString();
        try {
            byte[] body = rest.get().uri(URI.create(statsUrl + req.getRequestURI() + (query == null ? "" : "?" + query)))
                    .retrieve().body(byte[].class);
            return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(body);
        } catch (RestClientResponseException e) { // stats answered with an error (e.g. 404 for a new player): pass it on
            return ResponseEntity.status(e.getStatusCode()).build();
        } catch (Exception e) { // stats is not reachable
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
        }
    }
}
