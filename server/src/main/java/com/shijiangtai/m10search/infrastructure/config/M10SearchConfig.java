package com.shijiangtai.m10search.infrastructure.config;

import com.shijiangtai.m10search.application.SearchIndexPort;
import com.shijiangtai.m10search.infrastructure.elasticsearch.ElasticsearchSearchIndex;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.ObjectMapper;

/**
 * Wires the Elasticsearch HTTP adapter without adding an ES client dependency.
 *
 * <p>Scheduling is enabled here for the optional lightweight rebuild mode; the
 * scheduled bean itself only activates when {@code m10.search.rebuild.enabled=true}.
 */
@Configuration
@EnableScheduling
public class M10SearchConfig {

    @Bean
    public RestClient m10SearchRestClient(SearchProperties properties) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(timeoutMillis(properties.connectTimeout()));
        factory.setReadTimeout(timeoutMillis(properties.readTimeout()));
        return RestClient.builder()
                .baseUrl(properties.elasticsearchUrl())
                .requestFactory(factory)
                .build();
    }

    @Bean
    public SearchIndexPort searchIndexPort(
            RestClient m10SearchRestClient,
            ObjectMapper objectMapper) {
        return new ElasticsearchSearchIndex(m10SearchRestClient, objectMapper);
    }

    private static int timeoutMillis(Duration duration) {
        long millis = duration.toMillis();
        return (int) Math.max(1, Math.min(Integer.MAX_VALUE, millis));
    }
}
