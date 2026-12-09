package vn.anta.cloud;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import vn.anta.cloud.store.AntaStore;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class SecurityAndConcurrencyTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AntaStore store;

    private final ObjectMapper mapper = new ObjectMapper();

    private String userAToken;
    private String userBToken;
    private String adminToken;
    private String sampleYardId;

    @BeforeEach
    void setUpUsers() {
        AntaStore.UserRecord userA = store.findUserById("user-test-a");
        if (userA == null) {
            userA = store.createUser("user-test-a", "usera@anta.test", "User A", "pass123456", true);
        }
        AntaStore.UserRecord userB = store.findUserById("user-test-b");
        if (userB == null) {
            userB = store.createUser("user-test-b", "userb@anta.test", "User B", "pass123456", true);
        }
        AntaStore.UserRecord admin = store.findUserById("user-admin-01");
        assertNotNull(admin);

        userAToken = "Bearer " + store.issueTokenBundle(userA).get("accessToken");
        userBToken = "Bearer " + store.issueTokenBundle(userB).get("accessToken");
        adminToken = "Bearer " + store.issueTokenBundle(admin).get("accessToken");

        Map<String, Object> firstBranch = store.getBranches().get(0);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> yards = (List<Map<String, Object>>) firstBranch.get("yards");
        sampleYardId = yards.get(0).get("id").toString();
    }

    @Test
    void devEndpointsAndLabStubsAreDisabledByDefault() throws Exception {
        mockMvc.perform(get("/api/v1/public/config"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.features.sandboxPayment").value(false));

        MvcResult otpRes = mockMvc.perform(post("/api/v1/public/auth/otp/send")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"identifier\":\"victim@anta.test\",\"purpose\":\"reset\"}"))
                .andExpect(status().isOk())
                .andReturn();
        String challengeId = extractDataMap(otpRes).get("challengeId").toString();

        mockMvc.perform(get("/api/v1/dev/otp/" + challengeId))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("DEV_ENDPOINT_DISABLED"));

        mockMvc.perform(post("/api/v1/dev/payment-intents/pi-fake/pay")
                        .header("Authorization", userAToken))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("DEV_ENDPOINT_DISABLED"));

        mockMvc.perform(post("/api/v1/payments/intents")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"bookingId\":\"BK-1\",\"amount\":150000}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("DEV_ENDPOINT_DISABLED"));

        mockMvc.perform(post("/api/v1/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"yardId\":\"yard-01\"}"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(post("/api/v1/bookings")
                        .header("Authorization", userAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"yardId\":\"yard-01\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));
    }

    @Test
    void otpIsSingleUseEnforcesAttemptLimitAndBindsIdentifier() throws Exception {
        String challengeId = "challenge-" + UUID.randomUUID();
        store.saveOtpChallenge(challengeId, "usera@anta.test", "654321", Instant.now().plus(10, ChronoUnit.MINUTES));

        for (int i = 1; i <= 4; i++) {
            mockMvc.perform(post("/api/v1/public/auth/otp/verify")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"challengeId\":\"" + challengeId + "\",\"code\":\"000000\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("OTP_INVALID"));
        }
        mockMvc.perform(post("/api/v1/public/auth/otp/verify")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"challengeId\":\"" + challengeId + "\",\"code\":\"000000\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.error.code").value("OTP_TOO_MANY_ATTEMPTS"));

        mockMvc.perform(post("/api/v1/public/auth/otp/verify")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"challengeId\":\"" + challengeId + "\",\"code\":\"654321\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("OTP_EXPIRED"));

        String singleUseId = "challenge-" + UUID.randomUUID();
        store.saveOtpChallenge(singleUseId, "usera@anta.test", "112233", Instant.now().plus(10, ChronoUnit.MINUTES));

        MvcResult okRes = mockMvc.perform(post("/api/v1/public/auth/otp/verify")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"challengeId\":\"" + singleUseId + "\",\"code\":\"112233\"}"))
                .andExpect(status().isOk())
                .andReturn();
        String vToken = extractDataMap(okRes).get("verificationToken").toString();

        mockMvc.perform(post("/api/v1/public/auth/otp/verify")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"challengeId\":\"" + singleUseId + "\",\"code\":\"112233\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("OTP_EXPIRED"));

        mockMvc.perform(post("/api/v1/public/auth/reset-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"identifier\":\"userb@anta.test\",\"password\":\"hacked123\",\"verificationToken\":\"" + vToken + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_VERIFICATION_TOKEN"));
    }

    @Test
    void bookingHoldViewCancelAndPaymentIntentEnforceOwnership() throws Exception {
        Instant start = Instant.now().plus(48, ChronoUnit.HOURS).truncatedTo(ChronoUnit.HOURS);
        Instant end = start.plus(1, ChronoUnit.HOURS);

        MvcResult holdRes = mockMvc.perform(post("/api/v1/booking-holds")
                        .header("Authorization", userAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"yardId\":\"" + sampleYardId + "\",\"startsAt\":\"" + start + "\",\"endsAt\":\"" + end + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        String holdId = extractDataMap(holdRes).get("holdId").toString();

        mockMvc.perform(post("/api/v1/bookings")
                        .header("Authorization", userBToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"holdId\":\"" + holdId + "\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));

        MvcResult bookingRes = mockMvc.perform(post("/api/v1/bookings")
                        .header("Authorization", userAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"holdId\":\"" + holdId + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        String bookingId = extractDataMap(bookingRes).get("id").toString();

        mockMvc.perform(get("/api/v1/bookings/" + bookingId)
                        .header("Authorization", userBToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));

        mockMvc.perform(post("/api/v1/bookings/" + bookingId + "/cancel")
                        .header("Authorization", userBToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));

        mockMvc.perform(post("/api/v1/payment-intents")
                        .header("Authorization", userBToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"bookingId\":\"" + bookingId + "\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));

        mockMvc.perform(get("/api/v1/bookings/" + bookingId)
                        .header("Authorization", userAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PENDING_PAYMENT"));

        mockMvc.perform(get("/api/v1/bookings/" + bookingId)
                        .header("Authorization", adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(bookingId));

        mockMvc.perform(post("/api/v1/payment-intents")
                        .header("Authorization", userAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"bookingId\":\"" + bookingId + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.sandbox").value(false));

        mockMvc.perform(post("/api/v1/bookings/" + bookingId + "/cancel")
                        .header("Authorization", userAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CANCELLED"));

        mockMvc.perform(post("/api/v1/bookings/" + bookingId + "/cancel")
                        .header("Authorization", userAToken))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("INVALID_STATUS"));
    }

    @Test
    void concurrentHoldAndBookingRequestsCannotDoubleBookSameSlot() throws Exception {
        Instant start = Instant.now().plus(72, ChronoUnit.HOURS).truncatedTo(ChronoUnit.HOURS);
        Instant end = start.plus(1, ChronoUnit.HOURS);
        String holdBody = "{\"yardId\":\"" + sampleYardId + "\",\"startsAt\":\"" + start + "\",\"endsAt\":\"" + end + "\"}";

        int holdThreads = 12;
        ExecutorService pool = Executors.newFixedThreadPool(holdThreads);
        CountDownLatch startGate = new CountDownLatch(1);
        AtomicInteger holdOk = new AtomicInteger();
        AtomicInteger holdConflict = new AtomicInteger();
        List<Future<String>> holdFutures = new ArrayList<>();

        for (int i = 0; i < holdThreads; i++) {
            final String token = (i % 2 == 0) ? userAToken : userBToken;
            holdFutures.add(pool.submit(() -> {
                startGate.await();
                MvcResult res = mockMvc.perform(post("/api/v1/booking-holds")
                                .header("Authorization", token)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(holdBody))
                        .andReturn();
                int sc = res.getResponse().getStatus();
                if (sc == 200) {
                    holdOk.incrementAndGet();
                    return token + "|" + extractDataMap(res).get("holdId").toString();
                }
                if (sc == 409) {
                    holdConflict.incrementAndGet();
                }
                return null;
            }));
        }
        startGate.countDown();

        String winner = null;
        for (Future<String> f : holdFutures) {
            String val = f.get(15, TimeUnit.SECONDS);
            if (val != null) winner = val;
        }
        assertEquals(1, holdOk.get(), "Exactly one concurrent hold must succeed");
        assertEquals(holdThreads - 1, holdConflict.get(), "All other concurrent holds must receive 409 CONFLICT");
        assertNotNull(winner);

        String[] parts = winner.split("\\|", 2);
        String winnerToken = parts[0];
        String winnerHoldId = parts[1];

        int bookingThreads = 8;
        CountDownLatch bookingGate = new CountDownLatch(1);
        AtomicInteger bookingOk = new AtomicInteger();
        AtomicInteger bookingNotFound = new AtomicInteger();
        List<Future<?>> bookingFutures = new ArrayList<>();

        for (int i = 0; i < bookingThreads; i++) {
            bookingFutures.add(pool.submit(() -> {
                bookingGate.await();
                MvcResult res = mockMvc.perform(post("/api/v1/bookings")
                                .header("Authorization", winnerToken)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"holdId\":\"" + winnerHoldId + "\"}"))
                        .andReturn();
                int sc = res.getResponse().getStatus();
                if (sc == 200) bookingOk.incrementAndGet();
                else if (sc == 404) bookingNotFound.incrementAndGet();
                return null;
            }));
        }
        bookingGate.countDown();
        for (Future<?> f : bookingFutures) {
            f.get(15, TimeUnit.SECONDS);
        }
        pool.shutdownNow();

        assertEquals(1, bookingOk.get(), "Exactly one concurrent booking from the same hold must succeed");
        assertEquals(bookingThreads - 1, bookingNotFound.get(), "Duplicate hold consumptions must fail with 404");
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> extractDataMap(MvcResult res) throws Exception {
        Map<String, Object> root = mapper.readValue(res.getResponse().getContentAsString(), new TypeReference<>() {});
        return (Map<String, Object>) root.get("data");
    }
}
