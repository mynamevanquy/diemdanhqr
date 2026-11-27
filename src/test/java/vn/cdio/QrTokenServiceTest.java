package vn.cdio;

import org.junit.jupiter.api.Test;
import java.time.*;
import static org.assertj.core.api.Assertions.*;

class QrTokenServiceTest {
    private static final String KEY = "test-secret-key-at-least-thirty-two-bytes-long";
    private static final Instant TIME = Instant.ofEpochSecond(2_000_000_005L);
    private QrTokenService at(Instant time) { return new QrTokenService(KEY, Clock.fixed(time, ZoneOffset.UTC)); }

    @Test void acceptsValidTokenAndBindsItToTheSession() {
        var token = at(TIME).create(42);
        assertThat(at(TIME).verify(token.value())).isEqualTo(42);
        assertThat(token.expiresAt()).isEqualTo(2_000_000_020L);
    }

    @Test void rejectsExpiredFutureMalformedAndTamperedTokens() {
        String token = at(TIME).create(42).value();
        assertThatThrownBy(() -> at(TIME.plusSeconds(20)).verify(token)).isInstanceOf(ApiException.class).hasMessageContaining("hết hạn");
        assertThatThrownBy(() -> at(TIME.minusSeconds(20)).verify(token)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> at(TIME).verify(token.replaceFirst("42", "43"))).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> at(TIME).verify("broken.token")).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> at(TIME).verify("1.2.@@@@")).isInstanceOf(ApiException.class);
    }

    @Test void rejectsShortSigningKeys() {
        assertThatThrownBy(() -> new QrTokenService("short", Clock.systemUTC())).isInstanceOf(IllegalArgumentException.class);
    }
}
