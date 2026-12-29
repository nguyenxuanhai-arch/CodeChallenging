package com.codechallenge.auth.profile;

import com.codechallenge.auth.workload.WorkloadTokens;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.cloud.client.loadbalancer.LoadBalancerClient;
import org.springframework.cloud.client.loadbalancer.LoadBalancerInterceptor;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Component
@EnableScheduling
@org.springframework.context.annotation.Profile("!test")
class ProfileDelivery implements ProfileOutbox.ProfileWriter {
    private static final Logger LOG = LoggerFactory.getLogger(ProfileDelivery.class);
    private final RestClient client;
    private final ProfileOutbox outbox;
    private final WorkloadTokens tokens;

    ProfileDelivery(
            ProfileOutbox outbox,
            WorkloadTokens tokens,
            RestClient.Builder clients,
            SslBundles bundles,
            LoadBalancerClient discovery) {

        this.outbox = outbox;
        this.tokens = tokens;
        var http = HttpClient.newBuilder()
                .sslContext(bundles.getBundle("peer").createSslContext())
                .connectTimeout(Duration.ofSeconds(2))
                .build();
        var factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(Duration.ofSeconds(4));
        client = clients.baseUrl("https://user-service")
                .requestInterceptor((req, body, next) -> {
                    String id = org.slf4j.MDC.get("requestId");
                    if (id != null) req.getHeaders().set("X-Request-ID", id);
                    return next.execute(req, body);
                })
                .requestInterceptor(new LoadBalancerInterceptor(discovery))
                .requestFactory(factory)
                .build();
    }

    @Scheduled(fixedDelay = 2000)
    void deliver() {
        try {
            for (int i = 0; i < 20; i++) {
                if (!outbox.deliverNext(this)) break;
            }
        } catch (RestClientException | IllegalStateException | org.springframework.dao.DataAccessException ex) {
            LOG.warn(
                    "Profile delivery pending. Retrying after delay ({})",
                    ex.getClass().getSimpleName());
        }
    }

    @Override
    public void createIfAbsent(UUID userId) {
        var result = client.put()
                .uri("/internal/v1/profiles/{id}", userId)
                .headers(h -> h.setBearerAuth(tokens.profileGrant()))
                .retrieve()
                .toBodilessEntity();
        if (result.getStatusCode().value() != 204) throw new RestClientException("Profile not acknowledged");
    }
}
