package mk.penguin.stats;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/** "Match" is a reserved word in some databases, so the class is GameMatch and the table is matches. */
@Entity
@Table(name = "matches")
public class GameMatch {
    @Id
    @Column(length = 64)
    public String id;
    @Column(name = "started_at")
    public Instant startedAt;
    @Column(name = "ended_at")
    public Instant endedAt;
    @Column(name = "winner_id", length = 64)
    public String winnerId;

    protected GameMatch() {
    }

    GameMatch(String id, Instant startedAt, Instant endedAt, String winnerId) {
        this.id = id;
        this.startedAt = startedAt;
        this.endedAt = endedAt;
        this.winnerId = winnerId;
    }
}
