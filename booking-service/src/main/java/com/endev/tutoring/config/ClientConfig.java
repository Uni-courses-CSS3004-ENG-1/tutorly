package com.endev.tutoring.config;

import com.endev.tutoring.client.DownstreamProperties;
import com.endev.tutoring.exception.CorrelationId;
import org.slf4j.MDC;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

// Registers the outbound settings and builds the one RestClient that talks to the payment provider.
@Configuration
@EnableConfigurationProperties(DownstreamProperties.class)
public class ClientConfig {

    // Boot's injected builder, so Micrometer times every call (an in-process metric, not a public URL)
    @Bean
    RestClient paymentProvider(RestClient.Builder builder, DownstreamProperties downstream) {
        return downstream(builder, downstream);
    }

    // Shared by the bean above and the socket test, which passes RestClient.builder() and 200ms.
    // The address and both timeouts come from yaml; the correlation id comes from the current request.
    public static RestClient downstream(RestClient.Builder builder, DownstreamProperties downstream) {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(downstream.timeout());
        factory.setReadTimeout(downstream.timeout());
        return builder
                .baseUrl(downstream.baseUrl().toString())
                .requestFactory(factory)
                .requestInterceptor((request, body, execution) -> {
                    String id = MDC.get(CorrelationId.MDC_KEY);
                    if (id != null) {
                        request.getHeaders().set(CorrelationId.HEADER, id);
                    }
                    return execution.execute(request, body);
                })
                .build();
    }
}
