package vn.cdio;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.Base64;

@Service
public class QrTokenService {
    public static final long SLOT_SECONDS = 20;
    private final byte[] secret;
    private final Clock clock;

    public QrTokenService(@Value("${app.qr-secret}") String secret, Clock clock) {
        if (secret.getBytes(StandardCharsets.UTF_8).length < 32) {
            throw new IllegalArgumentException("QR_SECRET phải có ít nhất 32 byte.");
        }
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
        this.clock = clock;
    }

    public record Token(String value, long expiresAt) {}

    public Token create(long sessionId) {
        long slot = clock.instant().getEpochSecond() / SLOT_SECONDS;
        String payload = sessionId + "." + slot;
        return new Token(payload + "." + sign(payload), (slot + 1) * SLOT_SECONDS);
    }

    public long verify(String token) {
        try {
            String[] parts = token.split("\\.", -1);
            if (parts.length != 3) throw ApiException.badRequest("Mã QR không hợp lệ.");
            String payload = parts[0] + "." + parts[1];
            byte[] actual = Base64.getUrlDecoder().decode(parts[2]);
            byte[] expected = Base64.getUrlDecoder().decode(sign(payload));
            if (!MessageDigest.isEqual(actual, expected)) throw ApiException.badRequest("Chữ ký QR không hợp lệ.");
            long sessionId = Long.parseLong(parts[0]);
            long slot = Long.parseLong(parts[1]);
            if (slot != clock.instant().getEpochSecond() / SLOT_SECONDS) {
                throw ApiException.badRequest("Mã QR đã hết hạn. Hãy quét mã mới trên màn hình.");
            }
            if (sessionId < 1) throw ApiException.badRequest("Buổi học không hợp lệ.");
            return sessionId;
        } catch (IllegalArgumentException ex) {
            throw ApiException.badRequest("Mã QR không hợp lệ.");
        }
    }

    private String sign(String payload) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.GeneralSecurityException ex) {
            throw new IllegalStateException("Không thể ký mã QR", ex);
        }
    }
}
