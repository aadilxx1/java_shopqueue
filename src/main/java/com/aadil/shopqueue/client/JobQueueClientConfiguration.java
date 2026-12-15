package com.aadil.shopqueue.client;

import java.net.http.HttpClient;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

@Configuration
@EnableConfigurationProperties(JobQueueClientProperties.class)
class JobQueueClientConfiguration {

    @Bean
    JobQueueClient jobQueueClient(RestClient.Builder builder, JobQueueClientProperties properties) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(properties.connectTimeout())
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(properties.readTimeout());

        builder = builder
                .baseUrl(properties.baseUrl().toString())
                .requestFactory(requestFactory);
        if (properties.serviceToken() != null && !properties.serviceToken().isBlank()) {
            builder = builder.defaultHeader(HttpJobQueueClient.SERVICE_TOKEN_HEADER, properties.serviceToken());
        }
        return new HttpJobQueueClient(builder.build());
    }
}
