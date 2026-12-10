package vn.anta.auth.client;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.client.loadbalancer.LoadBalancerClient;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import vn.anta.auth.security.DevToolsGuard;

import java.net.URI;
import java.util.List;
import java.util.Map;

@Component
public class YardLookupClient {

    private final ObjectProvider<LoadBalancerClient> loadBalancerProvider;
    private final DevToolsGuard guard;
    private final String staticYardUrl;
    private final RestClient restClient = RestClient.create();

    public YardLookupClient(
            ObjectProvider<LoadBalancerClient> loadBalancerProvider,
            DevToolsGuard guard,
            @Value("${anta.services.yard-url:}") String staticYardUrl
    ) {
        this.loadBalancerProvider = loadBalancerProvider;
        this.guard = guard;
        this.staticYardUrl = staticYardUrl != null ? staticYardUrl.trim().replaceAll("/+$", "") : "";
    }

    private String resolveBaseUrl() {
        if (!staticYardUrl.isEmpty()) return staticYardUrl;
        LoadBalancerClient lb = loadBalancerProvider.getIfAvailable();
        if (lb == null) return null;
        ServiceInstance instance = lb.choose("YARD-SERVICE");
        return instance != null ? instance.getUri().toString() : null;
    }

    public List<Map<String, Object>> fetchBranchesBatch(List<String> branchIds) {
        if (branchIds == null || branchIds.isEmpty()) return List.of();
        String base = resolveBaseUrl();
        if (base == null) return List.of();
        try {
            List<Map<String, Object>> result = restClient.post()
                    .uri(URI.create(base + "/internal/branches/batch"))
                    .header(DevToolsGuard.HEADER_INTERNAL_KEY, guard.internalKey())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("ids", branchIds, "lat", 10.7721, "lng", 106.6951))
                    .retrieve()
                    .body(new ParameterizedTypeReference<>() {});
            return result != null ? result : List.of();
        } catch (Exception ex) {
            return List.of();
        }
    }
}
