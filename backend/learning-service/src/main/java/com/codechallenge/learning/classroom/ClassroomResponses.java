package com.codechallenge.learning.classroom;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.crypto.encrypt.Encryptors;
import org.springframework.security.crypto.encrypt.TextEncryptor;
import org.springframework.stereotype.Component;

@Component
class ClassroomResponses {
    private final JdbcClient db;
    private final ObjectMapper json;
    private final TextEncryptor encryptor;

    ClassroomResponses(
            JdbcClient db,
            ObjectMapper json,
            @Value("${learning.response-secret}") String secret,
            @Value("${learning.identity-secret}") String workloadSecret) {
        if (secret.isBlank() || secret.length() < 32 || secret.equals(workloadSecret)) {
            throw new IllegalArgumentException("A distinct Classroom response protection secret is required");
        }
        this.db = db;
        this.json = json;
        this.encryptor = Encryptors.delux(secret, "5ed6cb66e0aca9f4");
    }

    <T> T once(UUID actor, String operation, String key, Object input, Class<T> type, Supplier<T> change) {
        if (key == null || !key.matches("[A-Za-z0-9._-]{16,128}")) {
            throw new ClassroomError(org.springframework.http.HttpStatus.BAD_REQUEST, "INVALID_IDEMPOTENCY_KEY");
        }
        String fingerprint = digest(serialize(input));
        db.sql(
                        """
                DELETE FROM classroom_request
                 WHERE actor_id = ? AND operation = ? AND request_key = ? AND expires_at <= now()
                """)
                .params(actor, operation, key)
                .update();
        int inserted = db.sql(
                        """
                INSERT INTO classroom_request(actor_id, operation, request_key, fingerprint)
                VALUES (?, ?, ?, ?) ON CONFLICT DO NOTHING
                """)
                .params(actor, operation, key, fingerprint)
                .update();
        if (inserted == 0) {
            return db.sql(
                            """
                    SELECT fingerprint, response FROM classroom_request
                    WHERE actor_id = ? AND operation = ? AND request_key = ?
                    """)
                    .params(actor, operation, key)
                    .query((row, index) -> {
                        if (!fingerprint.equals(row.getString("fingerprint"))) {
                            throw ClassroomError.conflict("IDEMPOTENCY_MISMATCH");
                        }
                        return deserialize(encryptor.decrypt(row.getString("response")), type);
                    })
                    .single();
        }
        T response = change.get();
        db.sql(
                        """
                UPDATE classroom_request SET response = ?
                 WHERE actor_id = ? AND operation = ? AND request_key = ?
                """)
                .params(encryptor.encrypt(serialize(response)), actor, operation, key)
                .update();
        return response;
    }

    String cursor(String scope, UUID after) {
        return encryptor.encrypt("cursor:" + scope + ":" + after);
    }

    UUID after(String scope, String cursor) {
        if (cursor == null) return null;
        try {
            if (cursor.length() > 2048) throw new IllegalArgumentException("Cursor length");
            var value = encryptor.decrypt(cursor);
            var prefix = "cursor:" + scope + ":";
            if (!value.startsWith(prefix)) throw new IllegalArgumentException("Cursor scope");
            return UUID.fromString(value.substring(prefix.length()));
        } catch (IllegalArgumentException | IllegalStateException ex) {
            throw new ClassroomError(org.springframework.http.HttpStatus.BAD_REQUEST, "INVALID_CURSOR");
        }
    }

    @Scheduled(fixedDelay = 900000)
    void expire() {
        db.sql("DELETE FROM classroom_request WHERE expires_at <= now()").update();
    }

    private String serialize(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Cannot encode Classroom response", ex);
        }
    }

    private <T> T deserialize(String value, Class<T> type) {
        try {
            return json.readValue(value, type);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Cannot decode Classroom response", ex);
        }
    }

    static String digest(String text) {
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }
}
