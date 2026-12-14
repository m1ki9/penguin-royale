package mk.penguin.common;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;

public final class Json {
    public static final ObjectMapper MAPPER = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    private Json() {}
    public static String pack(MessageType type, Object data) {
        try {
            var node = MAPPER.createObjectNode();
            node.put("type", type.name());
            node.put("v", Envelope.VERSION);
            node.put("ts", System.currentTimeMillis());
            node.set("data", MAPPER.valueToTree(data == null ? java.util.Map.of() : data));
            return MAPPER.writeValueAsString(node);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
    public static Envelope unpack(String text) {
        try {
            Envelope env = MAPPER.readValue(text, Envelope.class);
            if (env.type() == null) throw new IllegalArgumentException("missing type");
            return env;
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("bad message", e);
        }
    }

    public static <T> T data(Envelope env, Class<T> cls) {
        try {
            return MAPPER.treeToValue(env.data(), cls);
        } catch (JsonProcessingException | IllegalArgumentException e) {
            throw new IllegalArgumentException("bad data", e);
        }
    }
}
