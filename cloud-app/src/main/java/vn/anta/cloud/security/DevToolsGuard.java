package vn.anta.cloud.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import vn.anta.cloud.store.AntaStore;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;

/**
 * Guards development-only endpoints (/api/v1/dev/*, lab stubs).
 * Disabled by default in production unless both DEV_TOOLS_ENABLED=true and a non-blank DEV_TOOLS_KEY are set.
 */
@Component
public class DevToolsGuard {

    public static final String HEADER_DEV_KEY = "X-Dev-Key";

    private final boolean enabled;
    private final String devKey;

    public DevToolsGuard(
            @Value("${anta.dev-tools.enabled:false}") boolean enabled,
            @Value("${anta.dev-tools.key:}") String devKey
    ) {
        this.enabled = enabled;
        this.devKey = devKey != null ? devKey.trim() : "";
    }

    public boolean isEnabled() {
        return enabled && !devKey.isEmpty();
    }

    /**
     * Returns null when access is permitted, or an error ResponseEntity (404 when disabled, 403 when key invalid).
     */
    public ResponseEntity<Map<String, Object>> checkAccess(String providedKey) {
        if (!isEnabled()) {
            return AntaStore.error(
                    HttpStatus.NOT_FOUND,
                    "DEV_ENDPOINT_DISABLED",
                    "Endpoint thử nghiệm đã bị tắt trên môi trường này"
            );
        }
        String candidate = providedKey != null ? providedKey.trim() : "";
        if (candidate.isEmpty() || !constantTimeEquals(devKey, candidate)) {
            return AntaStore.error(
                    HttpStatus.FORBIDDEN,
                    "INVALID_DEV_KEY",
                    "Thiếu hoặc sai khóa phát triển X-Dev-Key"
            );
        }
        return null;
    }

    public static boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null) return false;
        return MessageDigest.isEqual(
                a.getBytes(StandardCharsets.UTF_8),
                b.getBytes(StandardCharsets.UTF_8)
        );
    }
}
