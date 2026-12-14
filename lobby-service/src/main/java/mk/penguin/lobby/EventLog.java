package mk.penguin.lobby;

import org.springframework.stereotype.Component;

import java.util.ArrayDeque;
import java.util.List;

/** The last 40 things that happened (queue, matches, servers), shown on the dashboard. */
@Component
public class EventLog {
    public record Event(long t, String text) {
    }

    private static final int KEEP = 40;
    private final ArrayDeque<Event> events = new ArrayDeque<>();

    public synchronized void log(String text) {
        events.addLast(new Event(System.currentTimeMillis(), text));
        while (events.size() > KEEP)
            events.removeFirst();
    }

    public synchronized List<Event> recent() {
        return List.copyOf(events);
    }
}
