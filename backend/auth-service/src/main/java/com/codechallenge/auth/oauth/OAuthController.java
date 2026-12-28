package com.codechallenge.auth.oauth;

import com.codechallenge.auth.security.AuthCookies;
import com.codechallenge.auth.security.WebOrigin;
import java.net.URI;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
class OAuthController {
    private final OAuthService flows;
    private final OAuthCallback callbackHandler;
    private final org.springframework.core.env.Environment env;

    @GetMapping("/oauth/{provider}/authorize")
    ResponseEntity<?> authorize(
            @PathVariable String provider, @CookieValue(value = "cc_refresh", required = false) String previous) {
        var start = flows.start(provider, null, false, previous);
        return ResponseEntity.status(303)
                .location(start.url())
                .header("Set-Cookie", AuthCookies.cookie("cc_flow", start.browser(), "Lax"))
                .build();
    }

    @PostMapping("/oauth/{provider}/link-requests")
    ResponseEntity<?> link(
            @PathVariable String provider, @RequestHeader(value = "Authorization", required = false) String bearer) {
        var start = flows.start(provider, bearer, true, null);
        return ResponseEntity.ok()
                .header("Set-Cookie", AuthCookies.cookie("cc_flow", start.browser(), "Lax"))
                .body(Map.of("authorizationUrl", start.url()));
    }

    @GetMapping("/oauth/{provider}/callback")
    ResponseEntity<?> callback(
            @PathVariable String provider,
            @RequestParam String state,
            @RequestParam(required = false) String code,
            @RequestParam(required = false) String error,
            @CookieValue(value = "cc_flow", required = false) String browser) {
        var grant = callbackHandler.complete(provider, state, browser, code, error);
        var response = ResponseEntity.status(303)
                .location(URI.create(WebOrigin.read(env) + "/"))
                .header("Referrer-Policy", "no-referrer")
                .header(
                        "Set-Cookie",
                        ResponseCookie.from("cc_flow", "")
                                .path("/api/v1/auth")
                                .httpOnly(true)
                                .secure(true)
                                .sameSite("Lax")
                                .maxAge(0)
                                .build()
                                .toString());
        if (grant != null) response.header("Set-Cookie", AuthCookies.cookie("cc_refresh", grant.refresh(), "Strict"));
        return response.build();
    }
}
