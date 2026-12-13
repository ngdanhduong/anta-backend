package vn.anta.gateway;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import vn.anta.gateway.controller.GatewayRoutingController;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.forwardedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "eureka.client.enabled=false"
})
class ApiGatewayApplicationTests {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void routeTableCoversAllDomainAndPortalEndpoints() {
        assertEquals("AUTH-SERVICE", GatewayRoutingController.determineTargetService("/api/v1/public/auth/login"));
        assertEquals("AUTH-SERVICE", GatewayRoutingController.determineTargetService("/api/v1/dev/otp/ch-1"));
        assertEquals("AUTH-SERVICE", GatewayRoutingController.determineTargetService("/api/v1/admin/users"));
        assertEquals("YARD-SERVICE", GatewayRoutingController.determineTargetService("/api/v1/instance-info"));
        assertEquals("YARD-SERVICE", GatewayRoutingController.determineTargetService("/api/v1/public/branches"));
        assertEquals("YARD-SERVICE", GatewayRoutingController.determineTargetService("/api/v1/owner/submissions"));
        assertEquals("YARD-SERVICE", GatewayRoutingController.determineTargetService("/api/v1/admin/submissions/s1/approve"));
        assertEquals("BOOKING-SERVICE", GatewayRoutingController.determineTargetService("/api/v1/booking-holds"));
        assertEquals("BOOKING-SERVICE", GatewayRoutingController.determineTargetService("/api/v1/users/me/bookings"));
        assertEquals("BOOKING-SERVICE", GatewayRoutingController.determineTargetService("/api/v1/owner/bookings/b1/confirm"));
        assertEquals("BOOKING-SERVICE", GatewayRoutingController.determineTargetService("/api/v1/admin/bookings"));
        assertEquals("PAYMENT-SERVICE", GatewayRoutingController.determineTargetService("/api/v1/payment-intents"));
        assertEquals("PAYMENT-SERVICE", GatewayRoutingController.determineTargetService("/api/v1/dev/payment-intents/pi1/pay"));
        assertEquals("PAYMENT-SERVICE", GatewayRoutingController.determineTargetService("/api/v1/admin/refunds"));
        assertNull(GatewayRoutingController.determineTargetService("/api/v1/unknown-path"));
    }

    @Test
    void gatewayInfoPortalAndAdminStatsAuthWork() throws Exception {
        assertTrue(new ClassPathResource("static/index.html").exists(),
                "React frontend must be built into frontend/dist before packaging api-gateway");

        mockMvc.perform(get("/api/v1/gateway/info"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.architecture").value("microservices"));

        mockMvc.perform(get("/api/v1/admin/stats"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/portal/"))
                .andExpect(status().isOk())
                .andExpect(forwardedUrl("/index.html"));

        mockMvc.perform(get("/owner/"))
                .andExpect(status().isOk())
                .andExpect(forwardedUrl("/index.html"));

        mockMvc.perform(get("/admin/"))
                .andExpect(status().isOk())
                .andExpect(forwardedUrl("/index.html"));
    }
}
