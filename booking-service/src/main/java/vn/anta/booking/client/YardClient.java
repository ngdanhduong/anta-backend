package vn.anta.booking.client;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

import java.util.Map;

/**
 * OpenFeign client resolving YARD-SERVICE via Netflix Eureka + LoadBalancer locally,
 * or directly via SERVICE_YARD_URL on Azure Container Apps internal ingress.
 */
@FeignClient(name = "YARD-SERVICE", url = "${anta.services.yard-url:}")
public interface YardClient {

    @GetMapping("/api/v1/instance-info")
    Map<String, Object> getInstanceInfo();

    @GetMapping("/api/v1/yards")
    Map<String, Object> getYards();

    @GetMapping("/api/v1/yards/{id}/availability")
    Map<String, Object> checkAvailability(@PathVariable("id") String id);
}
