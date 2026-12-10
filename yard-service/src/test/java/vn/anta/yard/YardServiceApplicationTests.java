package vn.anta.yard;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import vn.anta.yard.store.YardStore;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "eureka.client.enabled=false",
        "anta.internal.key=test-mesh-key"
})
class YardServiceApplicationTests {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private YardStore store;

    @Test
    void catalogAndInternalBlockConflictWork() throws Exception {
        mockMvc.perform(get("/api/v1/public/branches?pageSize=2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(2));

        String yardId = "yard-blk-test";
        Instant start = Instant.now().plus(24, ChronoUnit.HOURS).truncatedTo(ChronoUnit.HOURS);
        Instant end = start.plus(1, ChronoUnit.HOURS);
        store.saveBlock(new YardStore.BlockRecord("blk-t1", "br-1", yardId, start, end, "Maintenance"));

        mockMvc.perform(get("/internal/blocks/conflict")
                        .header("X-Internal-Key", "test-mesh-key")
                        .param("yardId", yardId)
                        .param("startsAtMs", String.valueOf(start.toEpochMilli()))
                        .param("endsAtMs", String.valueOf(end.toEpochMilli())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.blocked").value(true));
    }
}
