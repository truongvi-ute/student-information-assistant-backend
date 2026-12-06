package vn.hcmute.edu.sia.config;

import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

@Configuration
public class AiServiceConfig {

    public static final String INTERNAL_API_KEY_HEADER = "X-Internal-Api-Key";

    @Bean
    public RestClient aiServiceRestClient(
            @Value("${app.ai-service.base-url:http://localhost:8000}") String baseUrl,
            @Value("${app.ai-service.connect-timeout-ms:5000}") long connectTimeoutMs,
            @Value("${app.ai-service.read-timeout-ms:90000}") long readTimeoutMs,
            @Value("${app.ai-service.internal-api-key:}") String internalApiKey
    ) {
        return configureRestClientBuilder(
                RestClient.builder(),
                baseUrl,
                connectTimeoutMs,
                readTimeoutMs,
                internalApiKey
        ).build();
    }

    public RestClient.Builder configureRestClientBuilder(
            RestClient.Builder builder,
            String baseUrl,
            long connectTimeoutMs,
            long readTimeoutMs,
            String internalApiKey
    ) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(Duration.ofMillis(connectTimeoutMs));
        requestFactory.setReadTimeout(Duration.ofMillis(readTimeoutMs));

        builder.baseUrl(baseUrl).requestFactory(requestFactory);
        if (internalApiKey != null && !internalApiKey.isBlank()) {
            builder.defaultHeader(INTERNAL_API_KEY_HEADER, internalApiKey.strip());
        }
        return builder;
    }
}
