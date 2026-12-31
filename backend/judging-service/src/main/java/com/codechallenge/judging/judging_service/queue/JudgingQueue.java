package com.codechallenge.judging.judging_service.queue;

import java.net.http.HttpClient;
import java.time.Duration;
import javax.sql.DataSource;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.cloud.client.loadbalancer.LoadBalancerClient;
import org.springframework.cloud.client.loadbalancer.LoadBalancerInterceptor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.web.client.RestClient;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "judging.consumer.enabled", havingValue = "true")
@EnableScheduling
class JudgingQueue {
    @Bean
    DataSource judgingDataSource(
            @Value("${spring.datasource.url}") String url,
            @Value("${spring.datasource.username}") String user,
            @Value("${spring.datasource.password}") String password) {
        return new DriverManagerDataSource(url, user, password);
    }

    @Bean
    Queue tasks(@Value("${judging.consumer.queue}") String name) {
        return new Queue(name, true);
    }

    @Bean
    Queue rejected(@Value("${judging.consumer.dlq}") String name) {
        return new Queue(name, true);
    }

    @Bean
    JudgingQuarantine quarantine(ConnectionFactory connection, @Value("${judging.consumer.dlq}") String queue) {
        return new JudgingQuarantine(connection, queue);
    }

    @Bean
    AttemptClient attempts(
            RestClient.Builder builder,
            SslBundles ssl,
            LoadBalancerClient discovery,
            @Value("${judging.worker.id}") String worker,
            @Value("${judging.worker.secret}") String secret) {
        var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .sslContext(ssl.getBundle("peer").createSslContext())
                .connectTimeout(Duration.ofSeconds(2))
                .build());
        factory.setReadTimeout(Duration.ofSeconds(4));
        var http = builder.requestInterceptor(new LoadBalancerInterceptor(discovery))
                .requestFactory(factory)
                .build();
        return new AttemptClient(http, worker, secret);
    }
}
