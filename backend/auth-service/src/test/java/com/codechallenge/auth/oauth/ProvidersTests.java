package com.codechallenge.auth.oauth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.codechallenge.auth.error.AuthError;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class ProvidersTests {
    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer server =
            MockRestServiceServer.bindTo(builder).build();

    private OAuthProviders provider(String name) {
        var env = new MockEnvironment()
                .withProperty("auth.origin", "https://cc.invalid")
                .withProperty("auth." + name + ".client-id", "fixture")
                .withProperty("auth." + name + ".client-secret", "fixture");
        return new OAuthProviders(env, builder.build(), token -> Jwt.withTokenValue(token)
                .header("alg", "RS256")
                .subject("stable")
                .audience(List.of("fixture"))
                .claim("nonce", "bound")
                .expiresAt(Instant.now().plusSeconds(30))
                .build());
    }

    @Test
    void googleNonce() {
        var client = provider("google");
        server.expect(
                        org.springframework.test.web.client.ExpectedCount.twice(),
                        requestTo("https://oauth2.googleapis.com/token"))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("code_verifier=proof")))
                .andRespond(withSuccess("{\"id_token\":\"fixture\"}", MediaType.APPLICATION_JSON));
        assertThrows(AuthError.class, () -> client.exchange("google", "code", "proof", "other"));
        assertEquals(
                "stable", client.exchange("google", "code", "proof", "bound").subject());
        server.verify();
    }

    @Test
    void githubSubject() {
        var client = provider("github");
        server.expect(requestTo("https://github.com/login/oauth/access_token"))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("code_verifier=proof")))
                .andRespond(withSuccess("{\"access_token\":\"fixture\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://api.github.com/user"))
                .andExpect(header("Authorization", "Bearer fixture"))
                .andRespond(withSuccess("{\"id\":123,\"login\":\"changeable\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://api.github.com/user/emails"))
                .andRespond(withSuccess(
                        "[{\"primary\":true,\"verified\":true,\"email\":\"fixture@example.invalid\"}]",
                        MediaType.APPLICATION_JSON));
        assertEquals(
                new OAuthProviders.Identity("123", "fixture@example.invalid"),
                client.exchange("github", "code", "proof", "unused"));
        server.verify();
    }
}
