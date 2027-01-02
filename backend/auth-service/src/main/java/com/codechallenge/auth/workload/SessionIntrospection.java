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
            @Value("${identity.judging-workers:}") String workers,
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
        for (var entry : Map.of("submission-service", submission, "learning-service", learning)
                .entrySet()) {
            String secret = entry.getValue();
            if (secret.isEmpty()) continue;
            if (secret.isBlank() || secret.length() < 32 || allowed.containsValue(secret))
                throw new IllegalArgumentException("Distinct workload credentials required");
            allowed.put(entry.getKey(), secret);
        }
        if (!workers.isEmpty()) {
            for (String entry : workers.split(",", -1)) {
                String[] pair = entry.split(":", 2);
                if (pair.length != 2
                        || !pair[0].matches("[A-Za-z0-9][A-Za-z0-9_-]{0,95}")
                        || pair[1].isBlank()
                        || pair[1].length() < 32
                        || allowed.containsValue(pair[1])
                        || allowed.putIfAbsent("judging-" + pair[0], pair[1]) != null)
                    throw new IllegalArgumentException("Invalid or duplicate worker credential");
            }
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
            @RequestParam String scope,
            jakarta.servlet.http.HttpServletRequest request) {
        if (request.getQueryString() != null
                || request.getParameterMap().size()
                        != ("urn:ietf:params:oauth:grant-type:token-exchange".equals(grant) ? 5 : 2)
                || request.getParameterValues("scope").length != 1
                || request.getParameterValues("grant_type").length != 1
                || java.util.Collections.list(request.getHeaders("Authorization"))
                                .size()
                        > 1) throw AuthError.invalid();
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
        if ("urn:ietf:params:oauth:grant-type:token-exchange".equals(grant)) {
            for (String name : java.util.List.of("subject_token", "subject_token_type", "audience")) {
                if (request.getParameterValues(name) == null || request.getParameterValues(name).length != 1)
                    throw AuthError.invalid();
            }
            if (!WorkloadTokens.delegationAllowed(client, request.getParameter("audience"), scope))
                throw new AuthError(403, "INVALID_SCOPE");
            if (!"urn:ietf:params:oauth:token-type:access_token".equals(request.getParameter("subject_token_type")))
                throw AuthError.invalid();
            // No caller-supplied user ID, role or actor is accepted.
            var principal = sessions.authenticate("Bearer " + request.getParameter("subject_token"));
            var expires = sessions.accessExpiry(principal.session());
            var issued = tokens.delegate(principal, expires, client, request.getParameter("audience"), scope);
            return Map.of(
                    "access_token",
                    issued,
                    "token_type",
                    "Bearer",
                    "issued_token_type",
                    "urn:ietf:params:oauth:token-type:access_token",
                    "expires_in",
                    Math.max(
                            0,
                            Math.min(
                                    WorkloadTokens.TTL,
                                    java.time.Duration.between(java.time.Instant.now(), expires)
                                            .toSeconds())),
                    "scope",
                    scope);
        }
        if (!"client_credentials".equals(grant)) throw new AuthError(403, "INVALID_SCOPE");
        return Map.of(
                "access_token", tokens.grant(client, scope), "token_type", "Bearer", "expires_in", WorkloadTokens.TTL);
    }

    @PostMapping(path = "/introspect", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    Map<String, Object> inspect(
            @RequestHeader(value = "Authorization", required = false) String auth,
            @RequestParam String token,
            jakarta.servlet.http.HttpServletRequest request) {
        tokens.requireInspector(auth);
        if (request.getQueryString() != null
                || request.getParameterMap().size() != 1
                || request.getParameterValues("token") == null
                || request.getParameterValues("token").length != 1) throw AuthError.invalid();
        try {
            if (token.contains(".")) {
                var delegated = tokens.delegation(token);
                Map<String, Object> actor = delegated.getClaim("act");
                if (!clients.containsKey(String.valueOf(actor.get("sub")))
                        || !clients.containsKey(delegated.getAudience().getFirst())) throw AuthError.denied();
                tokens.requireDelegationInspector(auth, delegated.getAudience().getFirst());
                var principal = sessions.requireSession(java.util.UUID.fromString(delegated.getClaimAsString("sid")));
                if (!principal.user().toString().equals(delegated.getSubject())) throw AuthError.denied();
                return Map.of(
                        "active",
                        true,
                        "sub",
                        principal.user(),
                        "roles",
                        principal.roles(),
                        "act",
                        delegated.getClaim("act"),
                        "aud",
                        delegated.getAudience(),
                        "scope",
                        delegated.getClaimAsString("scope"),
                        "sid",
                        principal.session(),
                        "exp",
                        delegated.getExpiresAt().getEpochSecond());
            }
            var principal = sessions.authenticate("Bearer " + token);
            return Map.of("active", true, "sub", principal.user(), "roles", principal.roles());
        } catch (AuthError ex) {
            if (ex.status != 401) throw ex;
            return Map.of("active", false);
        }
    }
}
