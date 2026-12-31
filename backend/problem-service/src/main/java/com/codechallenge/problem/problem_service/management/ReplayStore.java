package com.codechallenge.problem.problem_service.management;

import static com.codechallenge.problem.problem_service.management.ManagementError.unavailable;
import static com.codechallenge.problem.problem_service.management.ManagementInput.JSON;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

final class ReplayStore {
    private final JdbcTemplate db;

    ReplayStore(JdbcTemplate db) {
        this.db = db;
    }

    record Key(UUID actor, String scope, String key, String digest) {
        static Key of(UUID actor, String scope, String key, JsonNode data) {
            return new Key(actor, scope, key, fingerprint(data));
        }
    }

    private static String fingerprint(JsonNode node) {
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256")
                            .digest(JSON.writer()
                                    .with(com.fasterxml.jackson.databind.SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
                                    .writeValueAsBytes(JSON.convertValue(node, java.util.Map.class))));
        } catch (java.io.IOException | java.security.NoSuchAlgorithmException ex) {
            throw unavailable();
        }
    }

    private static ManagementError busy() {
        return new ManagementError(409, "OPERATION_IN_PROGRESS");
    }

    void lock(Key k) {
        if (!db.queryForObject(
                "SELECT pg_try_advisory_xact_lock(hashtextextended(?,0))",
                Boolean.class,
                k.actor() + ":" + k.scope() + ":" + k.key())) throw busy();
    }

    ObjectNode saved(Key k) {
        var saved = db.queryForList(
                "SELECT digest,result::text AS result FROM management_request WHERE actor=? AND operation=? AND request_key=?",
                k.actor(),
                k.scope(),
                k.key());
        if (saved.isEmpty()) return null;
        if (!k.digest().equals(saved.getFirst().get("digest"))) throw new ManagementError(409, "IDEMPOTENCY_MISMATCH");
        return ManagementInput.parse((String) saved.getFirst().get("result"));
    }

    void reserve(Key k, UUID owner) {
        if (db.update(
                        """
            INSERT INTO verification_claim VALUES (?,?,?,?,now()+interval '2 minutes')
            ON CONFLICT(actor,operation,request_key) DO UPDATE SET owner_id=excluded.owner_id,expires_at=excluded.expires_at
            WHERE verification_claim.expires_at<=now()
            """,
                        k.actor(),
                        k.scope(),
                        k.key(),
                        owner)
                != 1) throw busy();
    }

    int release(Key k, UUID owner) {
        return db.update(
                "DELETE FROM verification_claim WHERE actor=? AND operation=? AND request_key=? AND owner_id=?",
                k.actor(),
                k.scope(),
                k.key(),
                owner);
    }

    void commit(Key k, ManagementService.Reply reply) {
        ObjectNode result = JSON.createObjectNode();
        reply.body().fields().forEachRemaining(e -> {
            if (!e.getKey().equals("cases")) result.set(e.getKey(), e.getValue());
        });
        if (reply.etag() != null) result.put("_etag", reply.etag());
        db.update(
                "INSERT INTO management_request(actor,operation,request_key,digest,result) VALUES (?,?,?,?,?::jsonb)",
                k.actor(),
                k.scope(),
                k.key(),
                k.digest(),
                result.toString());
    }
}
