package com.codechallenge.auth.oauth;

import com.codechallenge.auth.error.AuthError;
import com.codechallenge.auth.session.domain.Grant;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
class OAuthCallback {
    private final OAuthService flows;
    private final OAuthProviders providers;
    // Commit state consumption before the remote call. A failed exchange must not reopen the flow.
    Grant complete(String provider, String state, String browser, String code, String error) {
        var flow = flows.consume(provider, state, browser);
        if (code == null || code.isBlank() || code.length() > 4096 || error != null) throw AuthError.invalid();
        var identity = providers.exchange(provider, code, flow.verifier(), flow.nonce());
        return flows.finish(flow, identity);
    }
}
