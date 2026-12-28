package com.codechallenge.auth.session.api;

import com.codechallenge.auth.account.AccountService;
import com.codechallenge.auth.account.Credentials;
import com.codechallenge.auth.api.Page;
import com.codechallenge.auth.error.AuthError;
import com.codechallenge.auth.security.AuthCookies;
import com.codechallenge.auth.security.WebOrigin;
import com.codechallenge.auth.session.application.SessionService;
import jakarta.validation.Valid;
import java.net.URI;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
class SessionController {
    private final AccountService accounts;
    private final SessionService sessions;
    private final org.springframework.core.env.Environment env;

    @PostMapping("/sessions")
    ResponseEntity<?> login(
            @Valid @RequestBody Credentials body,
            @CookieValue(value = "cc_refresh", required = false) String previous) {
        var grant = accounts.login(body.email(), body.password(), previous);
        return ResponseEntity.created(
                        URI.create("/api/v1/auth/sessions/" + grant.session().sessionId()))
                .header("Set-Cookie", AuthCookies.cookie("cc_refresh", grant.refresh(), "Strict"))
                .body(grant.session());
    }

    @PostMapping("/sessions/refresh")
    ResponseEntity<?> refresh(
            @CookieValue(value = "cc_refresh", required = false) String cookie,
            @RequestHeader(value = "Origin", required = false) String origin) {
        if (!WebOrigin.read(env).equals(origin)) throw AuthError.denied();
        var grant = sessions.refresh(cookie);
        return ResponseEntity.ok()
                .header("Set-Cookie", AuthCookies.cookie("cc_refresh", grant.refresh(), "Strict"))
                .body(grant.session());
    }

    @GetMapping("/sessions")
    Page<?> sessions(
            @RequestHeader(value = "Authorization", required = false) String bearer,
            @RequestParam(defaultValue = "20") int limit,
            @RequestParam(required = false) String cursor) {
        return sessions.list(bearer, limit, cursor);
    }

    @DeleteMapping("/sessions/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void revoke(@RequestHeader(value = "Authorization", required = false) String bearer, @PathVariable String id) {
        sessions.revoke(bearer, id);
    }
}
