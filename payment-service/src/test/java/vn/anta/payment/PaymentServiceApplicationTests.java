package vn.anta.payment;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "eureka.client.enabled=false",
        "anta.internal.key=test-mesh-key"
})
class PaymentServiceApplicationTests {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void devPaymentAndInternalStatsGuardWork() throws Exception {
        mockMvc.perform(post("/api/v1/dev/payment-intents/pi-1/pay"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("DEV_ENDPOINT_DISABLED"));

        mockMvc.perform(post("/api/v1/payments/intents")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"bookingId\":\"BK-1\",\"amount\":150000}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("DEV_ENDPOINT_DISABLED"));

        mockMvc.perform(post("/api/v1/payment-intents/pi-1/demo-pay"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/v1/payment-intents/pi-nonexistent/demo-checkout?sig=invalid"))
                .andExpect(status().isNotFound());

        mockMvc.perform(post("/api/v1/payment-intents/pi-nonexistent/demo-checkout/confirm?sig=invalid"))
                .andExpect(status().isNotFound());

        mockMvc.perform(get("/internal/stats"))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/internal/stats").header("X-Internal-Key", "test-mesh-key"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.payments.count").value(0));
    }
}
