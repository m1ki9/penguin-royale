package mk.penguin.common;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Base64;

/**
 * HMAC-SHA256 token: base64url(matchId|playerId|exp) + "." + base64url(hmac).
 * The lobby issues it; the game server checks it on its own with the shared secret.
 */
public final class Tokens {
    private static final Base64.Encoder ENC = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DEC = Base64.getUrlDecoder();

    private Tokens() {
    }

    public static String issue(String secret, String matchId, String playerId, long expMs) {
        String payload = ENC.encodeToString((matchId + "|" + playerId + "|" + expMs).getBytes(StandardCharsets.UTF_8));
        return payload + "." + ENC.encodeToString(hmac(secret, payload));
    }

    /** @return the playerId if the token is signed by us, for this match and not expired; otherwise null. */
    public static String verify(String secret, String token, String matchId) {
        try {
            if (token == null)
                return null;
            int dot = token.indexOf('.');
            if (dot < 0)
                return null;
            String payload = token.substring(0, dot);
            byte[] sig = DEC.decode(token.substring(dot + 1));
            if (!MessageDigest.isEqual(sig, hmac(secret, payload)))
                return null;
            String[] p = new String(DEC.decode(payload), StandardCharsets.UTF_8).split("\\|");
            if (p.length != 3 || !p[0].equals(matchId) || Long.parseLong(p[2]) < System.currentTimeMillis())
                return null;
            return p[1];
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static byte[] hmac(String secret, String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
