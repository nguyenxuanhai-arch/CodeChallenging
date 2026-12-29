package com.codechallenge.auth.workload;

import com.codechallenge.auth.error.AuthError;
import com.codechallenge.auth.session.application.SessionService;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/internal/v1")
class SessionIntrospection {
    private final WorkloadTokens tokens;
    private final SessionService sessions;
    private final Map<String, String> clients;

    SessionIntrospection(
            WorkloadTokens tokens,
            SessionService sessions,
            @Value("${identity.user-secret}") String user,
            @Value("${identity.gateway-secret}") String gateway,
            @Value("${identity.problem-secret:}") String problem,
            @Value("${IDENTITY_SUBMISSION_SECRET:}") String submission,
            @Value("${IDENTITY_LEARNING_SECRET:}") String learning) {
        if (user.isBlank() || gateway.isBlank() || user.length() < 32 || gateway.length() < 32 || user.equals(gateway))
            throw new IllegalArgumentException("Distinct workload credentials required");
        this.tokens = tokens;
        this.sessions = sessions;
        var allowed = new java.util.HashMap<>(Map.of("user-service", user, "api-gateway", gateway));
        if (!problem.isEmpty()) {
            if (problem.isBlank() || problem.length() < 32 || allowed.containsValue(problem))
                throw new IllegalArgumentException("Distinct workload credentials required");
            allowed.put("problem-service", problem);
        }
        if (!submission.isEmpty()) {
            if (submission.isBlank() || submission.length() < 32 || allowed.containsValue(submission))
                throw new IllegalArgumentException("Distinct workload credentials required");
            allowed.put("submission-service", submission);
        }
        if (!learning.isEmpty()) {
            if (learning.isBlank() || learning.length() < 32 || allowed.containsValue(learning))
                throw new IllegalArgumentException("Distinct workload credentials required");
            allowed.put("learning-service", learning);
        }
        clients = Map.copyOf(allowed);
    }

    @GetMapping("/jwks")
    Map<String, Object> keys() {
        return tokens.publicKeys();
    }

    @PostMapping(path = "/token", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    Map<String, Object> token(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestParam("grant_type") String grant,
            @RequestParam String scope) {
        if (auth == null || !auth.startsWith("Basic ")) throw AuthError.denied();
        String client;
        try {
            var pair = new String(Base64.getDecoder().decode(auth.substring(6)), StandardCharsets.UTF_8).split(":", 2);
            client = pair[0];
            if (pair.length != 2
                    || !clients.containsKey(client)
                    || !MessageDigest.isEqual(
                            clients.get(client).getBytes(StandardCharsets.UTF_8),
                            pair[1].getBytes(StandardCharsets.UTF_8))) throw AuthError.denied();
        } catch (IllegalArgumentException ex) {
            throw AuthError.denied();
        }
        if (!"client_credentials".equals(grant)) throw new AuthError(403, "INVALID_SCOPE");
        if ("learning-service".equals(client)) {
            if (!"grade-source:read".equals(scope)) throw new AuthError(403, "INVALID_SCOPE");
            return Map.of(
                    "access_token",
                    tokens.gradeSourceGrant(),
                    "token_type",
                    "Bearer",
                    "expires_in",
                    WorkloadTokens.TTL);
        }
        if ("submission-service".equals(client)
                && ("submission:config".equals(scope) || "submission:admission".equals(scope))) {
            return Map.of(
                    "access_token",
                    tokens.submissionGrant(scope),
                    "token_type",
                    "Bearer",
                    "expires_in",
                    WorkloadTokens.TTL);
        }
        if (!"session:inspect".equals(scope)) throw new AuthError(403, "INVALID_SCOPE");
        return Map.of(
                "access_token",
                tokens.introspectionGrant(client),
                "token_type",
                "Bearer",
                "expires_in",
                WorkloadTokens.TTL);
    }

    @PostMapping(path = "/introspect", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    Map<String, Object> inspect(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestParam String token,
            jakarta.servlet.http.HttpServletRequest request) {
        tokens.requireInspector(auth);
        if (request.getQueryString() != null) throw AuthError.invalid();
        try {
            var principal = sessions.authenticate("Bearer " + token);
            return Map.of("active", true, "sub", principal.user(), "roles", principal.roles());
        } catch (AuthError ex) {
            if (ex.status != 401) throw ex;
            return Map.of("active", false);
        }
    }
}
