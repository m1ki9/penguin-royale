package mk.penguin.stats;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

/** Spring Data repositories (one file, since they are small). */
interface PlayerRepo extends JpaRepository<Player, String> {
}

interface MatchRepo extends JpaRepository<GameMatch, String> {
}

interface MatchPlayerRepo extends JpaRepository<MatchPlayer, Long> {
    interface LeaderRow {
        String getPlayerId();

        String getName();

        long getMatches();

        long getWins();

        long getPushes();
    }

    /** People only (bots are left out), ranked by wins, then pushes, then fewer matches. */
    @Query("""
            select mp.playerId as playerId, p.name as name, count(mp) as matches,
                   sum(case when mp.place = 1 then 1 else 0 end) as wins, sum(mp.pushes) as pushes
            from MatchPlayer mp, Player p
            where p.id = mp.playerId and mp.playerId not like 'bot-%'
            group by mp.playerId, p.name
            order by sum(case when mp.place = 1 then 1 else 0 end) desc, sum(mp.pushes) desc, count(mp) asc
            """)
    List<LeaderRow> leaderboard(Pageable page);
}
