package mk.penguin.common;

import com.fasterxml.jackson.databind.JsonNode;

public record Envelope(MessageType type, int v, long ts, JsonNode data) {
    public static final int VERSION = 1;
}
