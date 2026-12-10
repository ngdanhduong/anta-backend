package vn.anta.auth;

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
import vn.anta.auth.store.AuthStore;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.UUID;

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
class AuthServiceApplicationTests {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AuthStore store;

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    @SuppressWarnings("unchecked")
    void loginResolveAndInternalKeyGuardWork() throws Exception {
        mockMvc.perform(get("/api/v1/public/config"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.features.sandboxPayment").value(false));

        mockMvc.perform(post("/api/v1/public/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"identifier\":\"x@anta.vn\",\"password\":\"123456\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("REGISTRATION_DISABLED"));

        MvcResult loginRes = mockMvc.perform(post("/api/v1/public/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"identifier\":\"admin@anta.vn\",\"password\":\"anta123456\"}"))
                .andExpect(status().isOk())
                .andReturn();
        Map<String, Object> root = mapper.readValue(loginRes.getResponse().getContentAsString(), new TypeReference<>() {});
        String token = ((Map<String, Object>) root.get("data")).get("accessToken").toString();

        mockMvc.perform(post("/internal/auth/resolve")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"authorization\":\"Bearer " + token + "\"}"))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/internal/auth/resolve")
                        .header("X-Internal-Key", "test-mesh-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"authorization\":\"Bearer " + token + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.authenticated").value(true))
                .andExpect(jsonPath("$.admin").value(true));

        String cid = "ch-" + UUID.randomUUID();
        store.saveOtpChallenge(cid, "customer@anta.vn", "123456", Instant.now().plus(10, ChronoUnit.MINUTES));
        mockMvc.perform(get("/api/v1/dev/otp/" + cid))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("DEV_ENDPOINT_DISABLED"));
    }
}
