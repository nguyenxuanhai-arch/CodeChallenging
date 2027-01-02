package com.codechallenge.learning.classroom;

import com.fasterxml.jackson.databind.JsonNode;
import java.net.URI;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class LabController {
    private final ClassroomIdentity identity;
    private final Labs labs;
    private final LabPeers peers;

    LabController(ClassroomIdentity identity, Labs labs, LabPeers peers) {
        this.identity = identity;
        this.labs = labs;
        this.peers = peers;
    }

    private ResponseEntity<JsonNode> result(int status, JsonNode body) {
        var response = ResponseEntity.status(status).cacheControl(CacheControl.noStore());
        if (body.has("revision")) response.eTag("\"" + body.get("revision").asText() + "\"");
        return response.body(body);
    }

    @GetMapping("/api/v1/classes/{clazz}/lab-drafts")
    ResponseEntity<JsonNode> drafts(
            @RequestHeader HttpHeaders h,
            @PathVariable UUID clazz,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") int limit) {
        return result(200, labs.drafts(identity.current(h), clazz, cursor, limit));
    }

    @PostMapping("/api/v1/classes/{clazz}/lab-drafts")
    ResponseEntity<JsonNode> create(
            @RequestHeader HttpHeaders h, @PathVariable UUID clazz, @RequestBody LabInput input) {
        return result(
                201, labs.saveDraft(identity.current(h), clazz, null, h.getFirst("Idempotency-Key"), null, input));
    }

    @GetMapping("/api/v1/classes/{clazz}/lab-drafts/{draft}")
    ResponseEntity<JsonNode> draft(@RequestHeader HttpHeaders h, @PathVariable UUID clazz, @PathVariable UUID draft) {
        return result(200, labs.readDraft(identity.current(h), clazz, draft));
    }

    @PutMapping("/api/v1/classes/{clazz}/lab-drafts/{draft}")
    ResponseEntity<JsonNode> save(
            @RequestHeader HttpHeaders h,
            @PathVariable UUID clazz,
            @PathVariable UUID draft,
            @RequestBody LabInput input) {
        return result(200, labs.saveDraft(identity.current(h), clazz, draft, null, h.getFirst("If-Match"), input));
    }

    @PostMapping("/api/v1/classes/{clazz}/lab-drafts/{draft}/publications")
    ResponseEntity<JsonNode> publish(@RequestHeader HttpHeaders h, @PathVariable UUID clazz, @PathVariable UUID draft) {
        return result(
                201,
                labs.publishDraft(
                        identity.current(h), clazz, draft, h.getFirst("Idempotency-Key"), h.getFirst("If-Match"), h));
    }

    @GetMapping("/api/v1/classes/{clazz}/lab-problem-versions/{version}")
    ResponseEntity<JsonNode> metadata(
            @RequestHeader HttpHeaders h, @PathVariable UUID clazz, @PathVariable String version) {
        return result(200, labs.metadata(identity.current(h), clazz, version, h));
    }

    @PostMapping("/api/v1/classes/{clazz}/labs")
    ResponseEntity<JsonNode> assign(
            @RequestHeader HttpHeaders h, @PathVariable UUID clazz, @RequestBody LabInput input) {
        var body = labs.assign(identity.current(h), clazz, h.getFirst("Idempotency-Key"), input, h);
        return ResponseEntity.created(URI.create("/api/v1/classes/" + clazz + "/labs/"
                        + body.path("labId").asText()))
                .cacheControl(CacheControl.noStore())
                .eTag("\"" + body.path("revision").asText() + "\"")
                .body(body);
    }

    @GetMapping("/api/v1/classes/{clazz}/labs")
    ResponseEntity<JsonNode> list(
            @RequestHeader HttpHeaders h,
            @PathVariable UUID clazz,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") int limit) {
        return result(200, labs.list(identity.current(h), clazz, cursor, limit));
    }

    @GetMapping("/api/v1/classes/{clazz}/labs/{lab}")
    ResponseEntity<JsonNode> read(@RequestHeader HttpHeaders h, @PathVariable UUID clazz, @PathVariable UUID lab) {
        return result(200, labs.read(identity.current(h), clazz, lab));
    }

    @PostMapping("/api/v1/classes/{clazz}/labs/{lab}/deadline-versions")
    ResponseEntity<JsonNode> extend(
            @RequestHeader HttpHeaders h,
            @PathVariable UUID clazz,
            @PathVariable UUID lab,
            @RequestBody LabInput.Deadline input) {
        return result(
                201,
                labs.extend(
                        identity.current(h), clazz, lab, h.getFirst("Idempotency-Key"), h.getFirst("If-Match"), input));
    }

    @PostMapping("/api/v1/classes/{clazz}/lab-access-restorations")
    ResponseEntity<JsonNode> restore(
            @RequestHeader HttpHeaders h, @PathVariable UUID clazz, @RequestBody LabInput.Restore input) {
        return result(201, labs.restore(identity.current(h), clazz, h.getFirst("Idempotency-Key"), input));
    }

    @PutMapping("/internal/v1/learning/lab-items/{item}/admissions/{operation}")
    ResponseEntity<JsonNode> admit(
            @RequestHeader HttpHeaders h,
            @PathVariable UUID item,
            @PathVariable UUID operation,
            @RequestBody LabInput.AdmissionInput input) {
        UUID user = peers.delegated(h, "submission-service", "submission:admission");
        return result(200, labs.admit(user, item, operation, input));
    }

    @GetMapping("/internal/v1/learning/problem-versions/{version}/access")
    ResponseEntity<JsonNode> access(@RequestHeader HttpHeaders h, @PathVariable String version) {
        return result(200, labs.versionAccess(peers.delegated(h, "problem-service", "lab:version:read"), version));
    }

    @PutMapping("/internal/v1/learning/labs/{lab}/grade-operations/{operation}")
    ResponseEntity<JsonNode> register(
            @RequestHeader HttpHeaders h,
            @PathVariable UUID lab,
            @PathVariable UUID operation,
            @RequestBody LabInput.GradeInput input) {
        peers.workload(h, "grade-operation:register");
        return result(200, labs.register(lab, operation, input));
    }

    @ExceptionHandler(LabError.class)
    ResponseEntity<ProblemDetail> problem(LabError error) {
        var p = ProblemDetail.forStatus(error.status);
        p.setProperty("code", error.getMessage());
        p.setProperty("traceId", UUID.randomUUID().toString());
        if (!error.field.isEmpty())
            p.setProperty("errors", java.util.List.of(Map.of("field", error.field, "code", error.getMessage())));
        return ResponseEntity.status(error.status)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .cacheControl(CacheControl.noStore())
                .body(p);
    }

    @ExceptionHandler(ClassroomError.class)
    ResponseEntity<ProblemDetail> session(ClassroomError error) {
        return problem(new LabError(error.status.value(), error.code, ""));
    }
}
