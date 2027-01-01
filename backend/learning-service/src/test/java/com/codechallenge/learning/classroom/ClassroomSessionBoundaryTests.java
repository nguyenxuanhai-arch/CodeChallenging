package com.codechallenge.learning.classroom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.ssl.SSLContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.ssl.SslBundle;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.http.client.MockClientHttpResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.client.RestClient;

@SpringBootTest(
        properties = {
            "server.ssl.enabled=false",
            "eureka.client.enabled=false",
            "eureka.client.tls.enabled=false",
            "learning.identity-secret=fixture-workload-identity-cc63-test",
            "learning.response-secret=fixture-response-safekeeping-cc63-test",
            "EUREKA_CLIENT_TLS_TRUST_STORE=file:unused.p12",
            "EUREKA_CLIENT_TLS_TRUST_STORE_PASSWORD=fixture",
        })
@AutoConfigureMockMvc
@Import(ClassroomSessionBoundaryTests.AuthFixture.class)
class ClassroomSessionBoundaryTests {
    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcClient db;

    @Autowired
    private AuthFixture auth;

    @Test
    void admissionCannotCreateClassButUserSessionWithSameInstructorCan() throws Exception {
        String title = "CC-63 " + UUID.randomUUID();
        int before = auth.inspections.get();
        mvc.perform(post("/api/v1/classes")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer admission")
                        .header("Idempotency-Key", UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"" + title + "\"}"))
                .andExpect(status().isUnauthorized());
        assertThat(classCount(title)).isZero();

        mvc.perform(post("/api/v1/classes")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer user-session")
                        .header("Idempotency-Key", UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"" + title + "\"}"))
                .andExpect(status().isCreated());
        assertThat(classCount(title)).isEqualTo(1);
        assertThat(db.sql("SELECT created_by FROM learning_class WHERE title = ?")
                        .param(title)
                        .query(UUID.class)
                        .single())
                .isEqualTo(auth.user);
        assertThat(auth.inspections.get() - before).isEqualTo(2);
    }

    private long classCount(String title) {
        return db.sql("SELECT count(*) FROM learning_class WHERE title = ?")
                .param(title)
                .query(Long.class)
                .single();
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class AuthFixture {
        private final UUID user = UUID.randomUUID();
        private final AtomicInteger inspections = new AtomicInteger();

        @Bean
        @Primary
        SslBundles fixtureBundles() throws Exception {
            var bundles = mock(SslBundles.class);
            var peer = mock(SslBundle.class);
            when(bundles.getBundle("peer")).thenReturn(peer);
            when(peer.createSslContext()).thenReturn(SSLContext.getDefault());
            return bundles;
        }

        @Bean
        @Primary
        RestClient.Builder fixtureAuthClient() {
            // Replace only Auth's HTTP boundary; ClassroomIdentity and JSON decoding stay real.
            return RestClient.builder().requestInterceptor((request, body, execution) -> {
                assertThat(request.getMethod()).isEqualTo(HttpMethod.POST);
                assertThat(request.getURI().getHost()).isEqualTo("auth-service");
                String form = new String(body, StandardCharsets.UTF_8);
                String reply;
                switch (request.getURI().getPath()) {
                    case "/internal/v1/token" -> {
                        assertThat(request.getHeaders().getFirst(HttpHeaders.AUTHORIZATION))
                                .startsWith("Basic ");
                        assertThat(form).isEqualTo("grant_type=client_credentials&scope=session%3Ainspect");
                        reply = "{\"access_token\":\"fixture-inspector\"}";
                    }
                    case "/internal/v1/introspect" -> {
                        assertThat(request.getHeaders().getFirst(HttpHeaders.AUTHORIZATION))
                                .isEqualTo("Bearer fixture-inspector");
                        assertThat(form).isIn("token=admission", "token=user-session");
                        inspections.incrementAndGet();
                        String delegation = form.equals("token=admission")
                                ? ",\"act\":{\"sub\":\"submission-service\"},\"aud\":[\"learning-service\"],"
                                        + "\"scope\":\"submission:admission\","
                                        + "\"sid\":\"22222222-2222-4222-8222-222222222222\",\"exp\":1893456000"
                                : "";
                        reply = "{\"active\":true,\"sub\":\"" + user + "\",\"roles\":[\"INSTRUCTOR\"]" + delegation
                                + "}";
                    }
                    default -> throw new AssertionError("Unexpected Auth endpoint");
                }
                var response = new MockClientHttpResponse(reply.getBytes(StandardCharsets.UTF_8), HttpStatus.OK);
                response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
                return response;
            });
        }
    }
}
