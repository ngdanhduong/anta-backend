package vn.anta.gateway.controller;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.client.discovery.DiscoveryClient;
import org.springframework.cloud.client.loadbalancer.LoadBalancerClient;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestClient;

import java.net.URI;
import java.util.*;

@RestController
@CrossOrigin(origins = "*")
public class GatewayRoutingController {

    private static final String HEADER_INTERNAL_KEY = "X-Internal-Key";

    @Value("${server.port:8080}")
    private int port;

    private final ObjectProvider<LoadBalancerClient> loadBalancerProvider;
    private final ObjectProvider<DiscoveryClient> discoveryProvider;
    private final String internalKey;
    private final Map<String, String> staticServiceUrls;
    private final RestClient restClient = RestClient.create();

    public GatewayRoutingController(
            ObjectProvider<LoadBalancerClient> loadBalancerProvider,
            ObjectProvider<DiscoveryClient> discoveryProvider,
            @Value("${anta.internal.key:anta-internal-mesh-key-2026}") String internalKey,
            @Value("${anta.services.auth-url:}") String authUrl,
            @Value("${anta.services.yard-url:}") String yardUrl,
            @Value("${anta.services.booking-url:}") String bookingUrl,
            @Value("${anta.services.payment-url:}") String paymentUrl
    ) {
        this.loadBalancerProvider = loadBalancerProvider;
        this.discoveryProvider = discoveryProvider;
        this.internalKey = internalKey != null ? internalKey.trim() : "";
        Map<String, String> urls = new LinkedHashMap<>();
        putIfPresent(urls, "AUTH-SERVICE", authUrl);
        putIfPresent(urls, "YARD-SERVICE", yardUrl);
        putIfPresent(urls, "BOOKING-SERVICE", bookingUrl);
        putIfPresent(urls, "PAYMENT-SERVICE", paymentUrl);
        this.staticServiceUrls = Map.copyOf(urls);
    }

    @GetMapping({"/", "/api/v1/gateway/info"})
    public Map<String, Object> getGatewayInfo() {
        Map<String, Object> info = new LinkedHashMap<>();
        info.put("gateway", "ANTA-API-GATEWAY");
        info.put("architecture", "microservices");
        info.put("port", port);
        info.put("status", "UP");
        info.put("serviceRegistry", staticServiceUrls.isEmpty() ? "Netflix Eureka (:8761)" : "Static Internal DNS + Eureka");

        Map<String, Object> services = new LinkedHashMap<>();
        DiscoveryClient dc = discoveryProvider.getIfAvailable();
        if (dc != null) {
            for (String serviceId : dc.getServices()) {
                List<ServiceInstance> instances = dc.getInstances(serviceId);
                services.put(serviceId, instances.stream().map(i -> i.getUri().toString()).toList());
            }
        }
        for (Map.Entry<String, String> e : staticServiceUrls.entrySet()) {
            services.putIfAbsent(e.getKey(), List.of(e.getValue()));
        }
        info.put("registeredServices", services);

        info.put("routeTable", List.of(
                Map.of("prefix", "/api/v1/auth/**, /api/v1/public/auth/**, /api/v1/dev/otp/**, /api/v1/users/** (except bookings), /api/v1/public/config, /api/v1/admin/users|roles|audit-events", "targetService", "AUTH-SERVICE"),
                Map.of("prefix", "/api/v1/instance-info, /api/v1/yards/**, /api/v1/public/branches/**, /api/v1/public/sports, /api/v1/media/**, /api/v1/owner/branches|submissions|courts|blocks, /api/v1/admin/branches|submissions", "targetService", "YARD-SERVICE"),
                Map.of("prefix", "/api/v1/booking-holds/**, /api/v1/bookings/**, /api/v1/users/me/bookings, /api/v1/owner/bookings/**, /api/v1/admin/bookings", "targetService", "BOOKING-SERVICE"),
                Map.of("prefix", "/api/v1/payment-intents/**, /api/v1/payments/**, /api/v1/dev/payment-intents/**, /api/v1/admin/payment-intents/**, /api/v1/admin/refunds/**", "targetService", "PAYMENT-SERVICE"),
                Map.of("prefix", "/api/v1/admin/stats", "targetService", "API-GATEWAY (BFF Aggregator)")
        ));
        return info;
    }

    @GetMapping("/api/v1/health/ready")
    public Map<String, Object> ready() {
        Map<String, Object> yardStats = fetchInternalStats("YARD-SERVICE");
        return Map.of(
                "status", "UP",
                "data", Map.of(
                        "ready", true,
                        "architecture", "microservices",
                        "branches", yardStats.getOrDefault("branches", 0),
                        "sports", yardStats.getOrDefault("sports", 0)
                )
        );
    }

    /** BFF Aggregation endpoint: combines real-time stats across all 4 domain microservices for Admin Portal. */
    @GetMapping("/api/v1/admin/stats")
    public ResponseEntity<Map<String, Object>> adminStats(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth
    ) {
        if (auth == null || !auth.startsWith("Bearer ")) {
            return error(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "Phiên đăng nhập không hợp lệ hoặc đã hết hạn");
        }
        String authBase = resolveBaseUrl("AUTH-SERVICE");
        if (authBase == null) {
            return error(HttpStatus.SERVICE_UNAVAILABLE, "SERVICE_UNAVAILABLE", "AUTH-SERVICE chưa sẵn sàng");
        }
        try {
            Map<String, Object> principal = restClient.post()
                    .uri(URI.create(authBase + "/internal/auth/resolve"))
                    .header(HEADER_INTERNAL_KEY, internalKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("authorization", auth))
                    .retrieve()
                    .body(new ParameterizedTypeReference<>() {});
            if (principal == null || !Boolean.TRUE.equals(principal.get("authenticated"))) {
                return error(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "Phiên đăng nhập không hợp lệ hoặc đã hết hạn");
            }
            if (!Boolean.TRUE.equals(principal.get("admin"))) {
                return error(HttpStatus.FORBIDDEN, "FORBIDDEN", "Tài khoản này không có quyền quản trị");
            }
        } catch (HttpStatusCodeException ex) {
            return error(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "Phiên đăng nhập không hợp lệ hoặc đã hết hạn");
        } catch (Exception ex) {
            return error(HttpStatus.BAD_GATEWAY, "BAD_GATEWAY", "Không xác thực được với AUTH-SERVICE");
        }

        Map<String, Object> authStats = fetchInternalStats("AUTH-SERVICE");
        Map<String, Object> bookingStats = fetchInternalStats("BOOKING-SERVICE");
        Map<String, Object> paymentStats = fetchInternalStats("PAYMENT-SERVICE");
        Map<String, Object> yardStats = fetchInternalStats("YARD-SERVICE");

        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("users", authStats.getOrDefault("users", Map.of("active", 0, "total", 0)));
        stats.put("bookings", bookingStats.getOrDefault("bookings", Map.of("confirmed", 0, "pending", 0, "cancelled", 0)));
        stats.put("payments", paymentStats.getOrDefault("payments", Map.of("count", 0, "paid", 0, "refunded", 0)));
        stats.put("openRefunds", paymentStats.getOrDefault("openRefunds", 0));
        stats.put("latePaymentsToReview", paymentStats.getOrDefault("latePaymentsToReview", 0));
        stats.put("pendingDeletions", authStats.getOrDefault("pendingDeletions", 0));
        stats.put("pendingBranchSubmissions", yardStats.getOrDefault("pendingBranchSubmissions", 0));
        return ResponseEntity.ok(Map.of("data", stats));
    }

    @RequestMapping(value = "/api/v1/**", method = {
            RequestMethod.GET, RequestMethod.POST, RequestMethod.PUT,
            RequestMethod.DELETE, RequestMethod.PATCH
    })
    public ResponseEntity<?> routeRequest(
            HttpServletRequest request,
            @RequestBody(required = false) byte[] body,
            HttpMethod method
    ) {
        String path = request.getRequestURI();
        String query = request.getQueryString();
        String targetService = determineTargetService(path);

        if (targetService == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("error", "NOT_FOUND", "message", "Không tìm thấy tuyến đường tương ứng tại API Gateway: " + path));
        }

        String baseUrl = resolveBaseUrl(targetService);
        if (baseUrl == null) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(Map.of(
                            "error", "SERVICE_UNAVAILABLE",
                            "targetService", targetService,
                            "message", "Hiện không có instance khả dụng nào của dịch vụ " + targetService + "."
                    ));
        }

        String targetUrl = baseUrl + path + (query != null ? "?" + query : "");
        try {
            RestClient.RequestBodySpec spec = restClient.method(method).uri(URI.create(targetUrl));
            Enumeration<String> headerNames = request.getHeaderNames();
            while (headerNames.hasMoreElements()) {
                String name = headerNames.nextElement();
                if (!name.equalsIgnoreCase(HttpHeaders.HOST)
                        && !name.equalsIgnoreCase(HttpHeaders.CONTENT_LENGTH)
                        && !name.equalsIgnoreCase(HEADER_INTERNAL_KEY)) {
                    spec.header(name, request.getHeader(name));
                }
            }
            if (body != null && body.length > 0) {
                spec.body(body);
                if (request.getContentType() != null) {
                    spec.contentType(MediaType.parseMediaType(request.getContentType()));
                }
            }
            ResponseEntity<byte[]> upstream = spec.retrieve().toEntity(byte[].class);
            HttpHeaders filtered = filterResponseHeaders(upstream.getHeaders());
            return ResponseEntity.status(upstream.getStatusCode()).headers(filtered).body(upstream.getBody());
        } catch (HttpStatusCodeException ex) {
            MediaType ct = ex.getResponseHeaders() != null && ex.getResponseHeaders().getContentType() != null
                    ? ex.getResponseHeaders().getContentType()
                    : MediaType.APPLICATION_JSON;
            return ResponseEntity.status(ex.getStatusCode())
                    .contentType(ct)
                    .body(ex.getResponseBodyAsByteArray());
        } catch (Exception ex) {
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                    .body(Map.of(
                            "error", "BAD_GATEWAY",
                            "targetInstance", baseUrl,
                            "message", "Lỗi kết nối tới microservice: " + ex.getMessage()
                    ));
        }
    }

    public static String determineTargetService(String path) {
        if (path == null) return null;

        // 1. Specific longest-prefix disambiguations first
        if (path.equals("/api/v1/users/me/bookings") || path.equals("/api/v1/user/me/bookings")) {
            return "BOOKING-SERVICE";
        }
        if (path.startsWith("/api/v1/dev/otp")) {
            return "AUTH-SERVICE";
        }
        if (path.startsWith("/api/v1/dev/payment-intents")) {
            return "PAYMENT-SERVICE";
        }

        // 2. Owner Portal routes
        if (path.startsWith("/api/v1/owner/bookings")) {
            return "BOOKING-SERVICE";
        }
        if (path.startsWith("/api/v1/owner/")) {
            return "YARD-SERVICE";
        }

        // 3. Admin Portal routes
        if (path.startsWith("/api/v1/admin/bookings")) {
            return "BOOKING-SERVICE";
        }
        if (path.startsWith("/api/v1/admin/payment-intents") || path.startsWith("/api/v1/admin/refunds")) {
            return "PAYMENT-SERVICE";
        }
        if (path.startsWith("/api/v1/admin/branches") || path.startsWith("/api/v1/admin/submissions")) {
            return "YARD-SERVICE";
        }
        if (path.startsWith("/api/v1/admin/users") || path.startsWith("/api/v1/admin/roles")
                || path.startsWith("/api/v1/admin/audit-events") || path.startsWith("/api/v1/admin/deletion-requests")) {
            return "AUTH-SERVICE";
        }

        // 4. Core Domain routes
        if (path.startsWith("/api/v1/auth") || path.startsWith("/api/v1/public/auth")
                || path.startsWith("/api/v1/users") || path.startsWith("/api/v1/user/")
                || path.startsWith("/api/v1/public/config") || path.equals("/api/v1/config")
                || path.startsWith("/api/v1/public/content")) {
            return "AUTH-SERVICE";
        }
        if (path.startsWith("/api/v1/instance-info") || path.startsWith("/api/v1/yards")
                || path.startsWith("/api/v1/public/branches") || path.startsWith("/api/v1/public/sports")
                || path.startsWith("/api/v1/branches") || path.startsWith("/api/v1/sports")
                || path.startsWith("/api/v1/media")) {
            return "YARD-SERVICE";
        }
        if (path.startsWith("/api/v1/booking-holds") || path.startsWith("/api/v1/bookings")) {
            return "BOOKING-SERVICE";
        }
        if (path.startsWith("/api/v1/payment-intents") || path.startsWith("/api/v1/payments")) {
            return "PAYMENT-SERVICE";
        }
        return null;
    }

    private String resolveBaseUrl(String serviceId) {
        String staticUrl = staticServiceUrls.get(serviceId);
        if (staticUrl != null && !staticUrl.isEmpty()) return staticUrl;
        LoadBalancerClient lb = loadBalancerProvider.getIfAvailable();
        if (lb == null) return null;
        ServiceInstance inst = lb.choose(serviceId);
        return inst != null ? inst.getUri().toString() : null;
    }

    private Map<String, Object> fetchInternalStats(String serviceId) {
        String base = resolveBaseUrl(serviceId);
        if (base == null) return Map.of();
        try {
            Map<String, Object> res = restClient.get()
                    .uri(URI.create(base + "/internal/stats"))
                    .header(HEADER_INTERNAL_KEY, internalKey)
                    .retrieve()
                    .body(new ParameterizedTypeReference<>() {});
            return res != null ? res : Map.of();
        } catch (Exception ex) {
            return Map.of();
        }
    }

    private static HttpHeaders filterResponseHeaders(HttpHeaders src) {
        HttpHeaders out = new HttpHeaders();
        if (src.getContentType() != null) out.setContentType(src.getContentType());
        if (src.getCacheControl() != null) out.setCacheControl(src.getCacheControl());
        return out;
    }

    private static void putIfPresent(Map<String, String> map, String key, String val) {
        if (val != null && !val.isBlank()) map.put(key, val.trim().replaceAll("/+$", ""));
    }

    private static ResponseEntity<Map<String, Object>> error(HttpStatus status, String code, String message) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("data", null);
        body.put("error", Map.of("code", code, "message", message));
        return ResponseEntity.status(status).body(body);
    }
}
