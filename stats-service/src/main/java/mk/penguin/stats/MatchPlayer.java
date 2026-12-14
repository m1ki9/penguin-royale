package mk.penguin.stats;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/** One player's result in one match. */
@Entity
@Table(name = "match_players",
        uniqueConstraints = @UniqueConstraint(columnNames = { "match_id", "player_id" }),
        indexes = @Index(columnList = "player_id"))
public class MatchPlayer {
    @Id
    @GeneratedValue
    public Long id;
    @Column(name = "match_id", nullable = false, length = 64)
    public String matchId;
    @Column(name = "player_id", nullable = false, length = 64)
    public String playerId;
    public int place;
    public int pushes;
    @Column(name = "survived_ms")
    public long survivedMs;

    protected MatchPlayer() {
    }

    MatchPlayer(String matchId, String playerId, int place, int pushes, long survivedMs) {
        this.matchId = matchId;
        this.playerId = playerId;
        this.place = place;
        this.pushes = pushes;
        this.survivedMs = survivedMs;
    }
}
