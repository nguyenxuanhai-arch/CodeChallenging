package com.codechallenge.problem.problem_service.catalog;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
class CatalogCursor {
    private final ObjectMapper mapper;
    private final SecretKeySpec key;

    CatalogCursor(ObjectMapper mapper, @Value("${catalog.cursor-secret}") String secret) {
        if (secret.isBlank() || secret.length() < 32) throw new IllegalArgumentException("Cursor key required");
        this.mapper = mapper;
        this.key = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
    }

    private byte[] sign(CatalogQuery query, UUID user, byte[] body) {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            mac.update(mapper.writeValueAsBytes(new Object[] {user, query}));
            return mac.doFinal(body);
        } catch (GeneralSecurityException | java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    String encode(CatalogQuery query, UUID user, CatalogQuery.Key last) {
        try {
            byte[] body = mapper.writeValueAsBytes(last);
            var encoder = Base64.getUrlEncoder().withoutPadding();
            return encoder.encodeToString(body) + "." + encoder.encodeToString(sign(query, user, body));
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    CatalogQuery.Key decode(CatalogQuery query, UUID user, String cursor) {
        if (cursor == null) return null;
        try {
            var parts = cursor.split("\\.", -1);
            if (parts.length != 2) throw CatalogError.invalid();
            var decoder = Base64.getUrlDecoder();
            byte[] body = decoder.decode(parts[0]);
            if (!MessageDigest.isEqual(sign(query, user, body), decoder.decode(parts[1]))) throw CatalogError.invalid();
            return mapper.readValue(body, CatalogQuery.Key.class);
        } catch (IllegalArgumentException | java.io.IOException e) {
            throw CatalogError.invalid();
        }
    }
}
