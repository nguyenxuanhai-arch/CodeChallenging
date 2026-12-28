package com.codechallenge.auth.profile;

import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class ProfileOutbox {
    public interface ProfileWriter {
        void createIfAbsent(UUID userId);
    }

    private final JdbcTemplate db;

    @Transactional
    public boolean deliverNext(ProfileWriter writer) {
        var pending = db.query(
                "select user_id,source_trace_id,request_id from auth_v1.profile_outbox "
                        + "where delivered_at is null order by created_at limit 1 for update skip locked",
                (r, n) -> new Pending(r.getObject(1, UUID.class), r.getString(2), r.getString(3)));
        if (pending.isEmpty()) return false;
        var item = pending.getFirst();
        long start = System.nanoTime();
        boolean delivered = false;
        String previous = org.slf4j.MDC.get("requestId");
        try (var request = org.slf4j.MDC.putCloseable(
                "requestId", item.requestId() == null ? UUID.randomUUID().toString() : item.requestId())) {
            try {
                writer.createIfAbsent(item.user());
                db.update(
                        "update auth_v1.profile_outbox set delivered_at=now(),source_trace_id=null,request_id=null where user_id=?",
                        item.user());
                delivered = true;
            } finally {
                org.slf4j.LoggerFactory.getLogger(ProfileOutbox.class)
                        .atInfo()
                        .addKeyValue("operation", "profile.deliver")
                        .addKeyValue("sourceTraceId", item.trace())
                        .addKeyValue("duration", (System.nanoTime() - start) / 1_000_000)
                        .addKeyValue("outcome", delivered ? "ACK" : "RETRY")
                        .log("Outbox");
            }
        } finally {
            if (previous != null) org.slf4j.MDC.put("requestId", previous);
        }
        return true;
    }

    private record Pending(UUID user, String trace, String requestId) {}
}
