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
        var pending = db.queryForList(
                "select user_id from auth_v1.profile_outbox where delivered_at is null order by created_at limit 1 for update skip locked",
                UUID.class);
        if (pending.isEmpty()) return false;
        UUID id = pending.getFirst();
        writer.createIfAbsent(id);
        db.update("update auth_v1.profile_outbox set delivered_at=now() where user_id=?", id);
        return true;
    }
}
