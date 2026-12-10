package vn.anta.auth.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import vn.anta.auth.store.AuthStore;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;

@Component
public class DevToolsGuard {

    public static final String HEADER_DEV_KEY = "X-Dev-Key";
    public static final String HEADER_INTERNAL_KEY = "X-Internal-Key";

    private final boolean enabled;
    private final String devKey;
    private final String internalKey;

    public DevToolsGuard(
            @Value("${anta.dev-tools.enabled:false}") boolean enabled,
            @Value("${anta.dev-tools.key:}") String devKey,
            @Value("${anta.internal.key:anta-internal-mesh-key-2026}") String internalKey
    ) {
        this.enabled = enabled;
        this.devKey = devKey != null ? devKey.trim() : "";
        this.internalKey = internalKey != null ? internalKey.trim() : "";
    }

    public boolean isEnabled() {
        return enabled && !devKey.isEmpty();
    }

    public String internalKey() {
        return internalKey;
    }

    public ResponseEntity<Map<String, Object>> checkDevAccess(String providedKey) {
        if (!isEnabled()) {
            return AuthStore.error(HttpStatus.NOT_FOUND, "DEV_ENDPOINT_DISABLED", "Endpoint thử nghiệm đã bị tắt trên môi trường này");
        }
        String candidate = providedKey != null ? providedKey.trim() : "";
        if (candidate.isEmpty() || !constantTimeEquals(devKey, candidate)) {
            return AuthStore.error(HttpStatus.FORBIDDEN, "INVALID_DEV_KEY", "Thiếu hoặc sai khóa phát triển X-Dev-Key");
        }
        return null;
    }

    public boolean isInternalAuthorized(String providedKey) {
        if (internalKey.isEmpty() || providedKey == null || providedKey.isBlank()) return false;
        return constantTimeEquals(internalKey, providedKey.trim());
    }

    public static boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null) return false;
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }
}
