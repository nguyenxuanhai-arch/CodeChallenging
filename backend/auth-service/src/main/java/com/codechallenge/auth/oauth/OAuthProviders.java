package com.codechallenge.auth.oauth;

import com.codechallenge.auth.error.AuthError;
import com.codechallenge.auth.security.WebOrigin;
import com.fasterxml.jackson.databind.JsonNode;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.core.env.Environment;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;

@Component
public class OAuthProviders {
    private final Environment env;
    private final RestClient http;
    private final org.springframework.security.oauth2.jwt.JwtDecoder google;

    OAuthProviders(Environment env, RestClient http, org.springframework.security.oauth2.jwt.JwtDecoder google) {
        this.env = env;
        this.http = http;
        this.google = google;
    }

    @org.springframework.beans.factory.annotation.Autowired
    public OAuthProviders(Environment env) {
        this(env, client(), decoder());
    }

    private static RestClient client() {
        var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build());
        factory.setReadTimeout(Duration.ofSeconds(8));
        return RestClient.builder().requestFactory(factory).build();
    }

    private static NimbusJwtDecoder decoder() {
        var google = NimbusJwtDecoder.withJwkSetUri("https://www.googleapis.com/oauth2/v3/certs")
                .build();
        google.setJwtValidator(JwtValidators.createDefaultWithIssuer("https://accounts.google.com"));
        return google;
    }

    public record Identity(String subject, String email) {
        @Override
        public String toString() {
            return "Identity[redacted]";
        }
    }

    private String setting(String provider, String key) {
        if (!provider.equals("google") && !provider.equals("github")) throw AuthError.invalid();
        String value = env.getProperty("auth." + provider + "." + key);
        if (value == null || value.isBlank()) throw AuthError.unavailable();
        return value;
    }

    private String callback(String provider) {
        return WebOrigin.read(env) + "/api/v1/auth/oauth/" + provider + "/callback";
    }

    public URI authorize(String provider, String state, String challenge, String nonce) {
        String id = setting(provider, "client-id");
        setting(provider, "client-secret");
        boolean oidc = provider.equals("google");
        var url = UriComponentsBuilder.fromUriString(
                        oidc
                                ? "https://accounts.google.com/o/oauth2/v2/auth"
                                : "https://github.com/login/oauth/authorize")
                .queryParam("response_type", "code")
                .queryParam("client_id", id)
                .queryParam("redirect_uri", callback(provider))
                .queryParam("scope", oidc ? "openid email" : "read:user user:email")
                .queryParam("state", state)
                .queryParam("code_challenge_method", "S256")
                .queryParam("code_challenge", challenge);
        if (oidc) url.queryParam("nonce", nonce);
        return url.build().encode().toUri();
    }

    public Identity exchange(String provider, String code, String verifier, String nonce) {
        String id = setting(provider, "client-id");
        var form = new LinkedMultiValueMap<String, String>();
        form.add("client_id", id);
        form.add("client_secret", setting(provider, "client-secret"));
        form.add("code", code);
        form.add("redirect_uri", callback(provider));
        form.add("grant_type", "authorization_code");
        form.add("code_verifier", verifier);
        boolean oidc = provider.equals("google");
        try {
            var result = http.post()
                    .uri(oidc ? "https://oauth2.googleapis.com/token" : "https://github.com/login/oauth/access_token")
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(form)
                    .retrieve()
                    .body(JsonNode.class);
            if (result == null || result.has("error")) throw AuthError.denied();
            if (oidc) {
                var jwt = google.decode(result.path("id_token").asText(""));
                if (!nonce.equals(jwt.getClaimAsString("nonce"))
                        || !java.util.List.of(id).equals(jwt.getAudience())
                        || (jwt.hasClaim("azp") && !id.equals(jwt.getClaimAsString("azp")))
                        || jwt.getExpiresAt() == null
                        || jwt.getSubject() == null
                        || jwt.getSubject().isBlank()) throw AuthError.denied();
                return new Identity(jwt.getSubject(), jwt.getClaimAsString("email"));
            }
            String token = result.path("access_token").asText("");
            if (token.isBlank()) throw AuthError.denied();
            var user = github("user", token);
            if (!user.path("id").isIntegralNumber()) throw AuthError.denied();
            var emails = github("user/emails", token);
            if (!emails.isArray()) throw AuthError.unavailable();
            String email = null;
            for (var entry : emails)
                if (entry.path("primary").asBoolean() && entry.path("verified").asBoolean())
                    email = entry.path("email").asText(null);
            return new Identity(user.get("id").asText(), email);
        } catch (org.springframework.security.oauth2.jwt.JwtException
                | org.springframework.web.client.HttpClientErrorException ex) {
            throw AuthError.denied();
        } catch (org.springframework.web.client.RestClientException ex) {
            throw AuthError.unavailable();
        }
    }

    private JsonNode github(String path, String token) {
        var data = http.get()
                .uri("https://api.github.com/" + path)
                .headers(h -> h.setBearerAuth(token))
                .retrieve()
                .body(JsonNode.class);
        if (data == null) throw AuthError.unavailable();
        return data;
    }
}
