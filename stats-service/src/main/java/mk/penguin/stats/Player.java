package mk.penguin.stats;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "players")
public class Player {
    @Id
    @Column(length = 64)
    public String id;
    @Column(nullable = false, length = 32)
    public String name;
    @Column(name = "created_at", nullable = false)
    public Instant createdAt;

    protected Player() {
    }

    Player(String id, String name) {
        this.id = id;
        this.name = name;
        this.createdAt = Instant.now();
    }
}
