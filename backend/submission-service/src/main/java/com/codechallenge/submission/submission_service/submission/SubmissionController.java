package com.codechallenge.submission.submission_service.submission;

import java.net.URI;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
class SubmissionController {
    private final Peers peers;
    private final Intake intake;
    private final History history;
    private final Rejudges rejudges;

    SubmissionController(Peers peers, Intake intake, History history, Rejudges rejudges) {
        this.peers = peers;
        this.intake = intake;
        this.history = history;
        this.rejudges = rejudges;
    }

    @PostMapping("/submissions")
    ResponseEntity<Submission.Receipt> submit(@RequestHeader HttpHeaders headers, @RequestBody Submission.Input input) {
        var actor = peers.current(headers);
        var keys = headers.get("Idempotency-Key");
        if (keys == null || keys.size() != 1) throw new Submission.Failure(400, "INVALID_KEY");
        var receipt = intake.accept(actor.sub(), keys.getFirst(), input);
        return ResponseEntity.created(URI.create("/api/v1/submissions/" + receipt.receiptId()))
                .body(receipt);
    }

    @GetMapping("/submissions")
    History.Page list(
            @RequestHeader HttpHeaders headers,
            @ModelAttribute History.Filter filter,
            @RequestParam(defaultValue = "20") int limit,
            @RequestParam(required = false) UUID cursor) {
        return history.list(peers.current(headers).sub(), filter, limit, cursor);
    }

    @GetMapping({"/submissions/{id}", "/submissions/{id}/results/{version}"})
    History.Detail detail(
            @RequestHeader HttpHeaders headers,
            @PathVariable UUID id,
            @PathVariable(required = false) Integer version) {
        return history.detail(peers.current(headers).sub(), id, version);
    }

    @PostMapping("/admin/rejudges")
    ResponseEntity<Map<String, UUID>> create(@RequestHeader HttpHeaders headers, @RequestBody Submission.Rejudge body) {
        var admin = peers.current(headers).admin();
        var keys = headers.get("Idempotency-Key");
        if (keys == null || keys.size() != 1) throw new Submission.Failure(400, "INVALID_KEY");
        var batch = rejudges.create(admin, keys.getFirst(), body);
        return ResponseEntity.created(URI.create("/api/v1/admin/rejudges/" + batch))
                .body(Map.of("batchId", batch));
    }

    @GetMapping({"/admin/rejudges/{id}", "/admin/rejudges/{id}/differences"})
    Rejudges.Preview preview(@RequestHeader HttpHeaders headers, @PathVariable UUID id) {
        peers.current(headers).admin();
        return rejudges.preview(id);
    }

    @PostMapping("/admin/rejudges/{id}/{decision:apply|cancel}")
    ResponseEntity<Void> decide(
            @RequestHeader HttpHeaders headers, @PathVariable UUID id, @PathVariable String decision) {
        rejudges.decide(peers.current(headers).admin(), id, decision.equals("apply"));
        return ResponseEntity.noContent().build();
    }
}
