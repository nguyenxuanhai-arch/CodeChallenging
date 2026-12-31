package com.codechallenge.submission.submission_service.submission;

import java.net.URI;
import java.util.List;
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

    @PostMapping("/admin/rejudge-batches")
    ResponseEntity<Batch> create(@RequestHeader HttpHeaders headers, @RequestBody Submission.Rejudge body) {
        var admin = peers.current(headers).admin();
        var keys = headers.get("Idempotency-Key");
        if (keys == null || keys.size() != 1 || !keys.getFirst().matches("[A-Za-z0-9._-]{16,128}"))
            throw new Submission.Failure(400, "INVALID_KEY");
        var batch = rejudges.create(admin, keys.getFirst(), body);
        return batch(batch, 202);
    }

    record Change(UUID receiptId, int beforeResultVersion, String previewVerdict) {}

    record Batch(UUID batchId, String state, int affectedReceipts, List<Change> beforeAfter) {}

    private ResponseEntity<Batch> batch(UUID id, int status) {
        var view = rejudges.preview(id);
        var state =
                switch (view.state()) {
                    case "RUNNING" -> "REQUESTED";
                    case "PREVIEW" -> "PREVIEW_READY";
                    default -> view.state();
                };
        var changes = view.differences().stream()
                .filter(d -> d.baseVersion() > 0 && d.newVerdict() != null)
                .map(d -> new Change(d.receiptId(), d.baseVersion(), d.newVerdict()))
                .toList();
        return ResponseEntity.status(status)
                .eTag(rejudges.tag(view))
                .body(new Batch(id, state, view.differences().size(), changes));
    }

    @GetMapping("/admin/rejudge-batches/{batchId}")
    ResponseEntity<Batch> preview(@RequestHeader HttpHeaders headers, @PathVariable UUID batchId) {
        peers.current(headers).admin();
        return batch(batchId, 200);
    }

    record Decision(String decision, String reason) {}

    @PostMapping("/admin/rejudge-batches/{batchId}/decisions")
    ResponseEntity<Batch> decide(
            @RequestHeader HttpHeaders headers, @PathVariable UUID batchId, @RequestBody Decision body) {
        var actor = peers.current(headers).admin();
        var keys = headers.get("Idempotency-Key");
        if (keys == null || keys.size() != 1 || !keys.getFirst().matches("[A-Za-z0-9._-]{16,128}"))
            throw new Submission.Failure(400, "INVALID_KEY");
        var tags = headers.get(HttpHeaders.IF_MATCH);
        if (tags == null || tags.size() != 1) throw new Submission.Failure(428, "PRECONDITION_REQUIRED");
        if (Submission.blank(body.reason())
                || body.reason().length() > 500
                || (!"APPROVE_APPLY".equals(body.decision()) && !"CANCEL".equals(body.decision())))
            throw Submission.invalid();
        rejudges.decide(
                actor,
                batchId,
                "APPROVE_APPLY".equals(body.decision()),
                keys.getFirst(),
                tags.getFirst(),
                body.reason());
        return batch(batchId, 202);
    }
}
