package vn.anta.yard.controller;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import vn.anta.yard.client.MeshClients;
import vn.anta.yard.store.YardStore;

import java.util.*;

/** Internal service-to-service endpoints consumed by booking-service, auth-service, and api-gateway. */
@RestController
@RequestMapping("/internal")
public class YardInternalController {

    private final YardStore store;
    private final MeshClients mesh;

    public YardInternalController(YardStore store, MeshClients mesh) {
        this.store = store;
        this.mesh = mesh;
    }

    @GetMapping("/yards/{yardId}")
    public ResponseEntity<?> getYardInfo(
            @RequestHeader(value = MeshClients.HEADER_INTERNAL_KEY, required = false) String key,
            @PathVariable String yardId
    ) {
        if (!mesh.isInternalAuthorized(key)) return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        Map<String, Object> info = store.findYardWithBranch(yardId);
        if (info == null) return ResponseEntity.notFound().build();
        return ResponseEntity.ok(info);
    }

    @GetMapping("/branches/{id}")
    public ResponseEntity<?> getBranch(
            @RequestHeader(value = MeshClients.HEADER_INTERNAL_KEY, required = false) String key,
            @PathVariable String id
    ) {
        if (!mesh.isInternalAuthorized(key)) return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        Map<String, Object> branch = store.findBranch(id);
        if (branch == null) return ResponseEntity.notFound().build();
        return ResponseEntity.ok(store.enrichBranchImages(branch));
    }

    @PostMapping("/branches/batch")
    public ResponseEntity<?> batchBranches(
            @RequestHeader(value = MeshClients.HEADER_INTERNAL_KEY, required = false) String key,
            @RequestBody(required = false) Map<String, Object> req
    ) {
        if (!mesh.isInternalAuthorized(key)) return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        List<String> ids = (req != null && req.get("ids") instanceof List<?> list)
                ? list.stream().map(Object::toString).toList()
                : List.of();
        double lat = req != null ? YardStore.number(req.get("lat"), 10.7721) : 10.7721;
        double lng = req != null ? YardStore.number(req.get("lng"), 106.6951) : 106.6951;
        List<Map<String, Object>> out = new ArrayList<>();
        for (String id : ids) {
            Map<String, Object> b = store.findBranch(id);
            if (b != null) out.add(store.branchWithDistance(b, lat, lng));
        }
        return ResponseEntity.ok(out);
    }

    @GetMapping("/blocks/conflict")
    public ResponseEntity<?> blockConflict(
            @RequestHeader(value = MeshClients.HEADER_INTERNAL_KEY, required = false) String key,
            @RequestParam String yardId,
            @RequestParam long startsAtMs,
            @RequestParam long endsAtMs
    ) {
        if (!mesh.isInternalAuthorized(key)) return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        return ResponseEntity.ok(Map.of("blocked", store.hasBlockConflict(yardId, startsAtMs, endsAtMs)));
    }

    @GetMapping("/stats")
    public ResponseEntity<?> stats(@RequestHeader(value = MeshClients.HEADER_INTERNAL_KEY, required = false) String key) {
        if (!mesh.isInternalAuthorized(key)) return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        return ResponseEntity.ok(Map.of(
                "pendingBranchSubmissions", store.countPendingSubmissions(),
                "branches", store.getBranches().size(),
                "sports", store.getSports().size()
        ));
    }
}
