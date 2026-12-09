package vn.anta.cloud;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import vn.anta.cloud.store.AntaStore;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "anta.dev-tools.enabled=true",
        "anta.dev-tools.key=test-dev-key-2026"
})
class DevToolsEnabledModeTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AntaStore store;

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void devEndpointsRequireValidDevKeyAndOwnershipWhenEnabled() throws Exception {
        mockMvc.perform(get("/api/v1/public/config"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.features.sandboxPayment").value(true));

        String challengeId = "challenge-dev-" + UUID.randomUUID();
        store.saveOtpChallenge(challengeId, "dev@anta.test", "778899", Instant.now().plus(10, ChronoUnit.MINUTES));

        mockMvc.perform(get("/api/v1/dev/otp/" + challengeId))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("INVALID_DEV_KEY"));

        mockMvc.perform(get("/api/v1/dev/otp/" + challengeId)
                        .header("X-Dev-Key", "wrong-key"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("INVALID_DEV_KEY"));

        mockMvc.perform(get("/api/v1/dev/otp/" + challengeId)
                        .header("X-Dev-Key", "test-dev-key-2026"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.code").value("778899"));

        AntaStore.UserRecord owner = store.findUserById("user-dev-owner");
        if (owner == null) owner = store.createUser("user-dev-owner", "devowner@anta.test", "Dev Owner", "pass123456", true);
        AntaStore.UserRecord other = store.findUserById("user-dev-other");
        if (other == null) other = store.createUser("user-dev-other", "devother@anta.test", "Dev Other", "pass123456", true);

        String ownerToken = "Bearer " + store.issueTokenBundle(owner).get("accessToken");
        String otherToken = "Bearer " + store.issueTokenBundle(other).get("accessToken");

        Map<String, Object> firstBranch = store.getBranches().get(0);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> yards = (List<Map<String, Object>>) firstBranch.get("yards");
        String yardId = yards.get(0).get("id").toString();

        Instant start = Instant.now().plus(96, ChronoUnit.HOURS).truncatedTo(ChronoUnit.HOURS);
        Instant end = start.plus(1, ChronoUnit.HOURS);

        MvcResult holdRes = mockMvc.perform(post("/api/v1/booking-holds")
                        .header("Authorization", ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"yardId\":\"" + yardId + "\",\"startsAt\":\"" + start + "\",\"endsAt\":\"" + end + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        String holdId = extractDataMap(holdRes).get("holdId").toString();

        MvcResult bookRes = mockMvc.perform(post("/api/v1/bookings")
                        .header("Authorization", ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"holdId\":\"" + holdId + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        String bookingId = extractDataMap(bookRes).get("id").toString();

        MvcResult piRes = mockMvc.perform(post("/api/v1/payment-intents")
                        .header("Authorization", ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"bookingId\":\"" + bookingId + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.sandbox").value(true))
                .andReturn();
        String intentId = extractDataMap(piRes).get("id").toString();

        mockMvc.perform(post("/api/v1/dev/payment-intents/" + intentId + "/pay")
                        .header("Authorization", ownerToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("INVALID_DEV_KEY"));

        mockMvc.perform(post("/api/v1/dev/payment-intents/" + intentId + "/pay")
                        .header("Authorization", otherToken)
                        .header("X-Dev-Key", "test-dev-key-2026"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));

        mockMvc.perform(post("/api/v1/dev/payment-intents/" + intentId + "/pay")
                        .header("Authorization", ownerToken)
                        .header("X-Dev-Key", "test-dev-key-2026"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.outcome").value("SUCCEEDED"));

        mockMvc.perform(post("/api/v1/dev/payment-intents/" + intentId + "/pay")
                        .header("Authorization", ownerToken)
                        .header("X-Dev-Key", "test-dev-key-2026"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("ALREADY_PAID"));
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> extractDataMap(MvcResult res) throws Exception {
        Map<String, Object> root = mapper.readValue(res.getResponse().getContentAsString(), new TypeReference<>() {});
        return (Map<String, Object>) root.get("data");
    }
}
