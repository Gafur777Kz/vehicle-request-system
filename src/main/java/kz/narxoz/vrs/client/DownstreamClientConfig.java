package kz.narxoz.vrs.client;

import org.slf4j.MDC;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

// RestClient к сервису диспетчера. Адрес и timeout только из DownstreamProperties
@Configuration
public class DownstreamClientConfig {

    // Builder от Spring Boot, поэтому вызовы попадают в метрики (Micrometer)
    @Bean
    public RestClient downstreamClient(RestClient.Builder builder, DownstreamProperties props) {
        return downstream(builder, props);
    }

    // static, чтобы тест мог собрать клиент без Spring: RestClient.builder() и свой timeout
    public static RestClient downstream(RestClient.Builder builder, DownstreamProperties props) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(props.timeout());
        factory.setReadTimeout(props.timeout());
        return builder
                .baseUrl(props.baseUrl().toString())
                .requestFactory(factory)
                // тот же X-Correlation-Id, что пришёл к нам, уходит дальше соседу
                .requestInterceptor((request, body, execution) -> {
                    String id = MDC.get("correlationId");
                    if (id != null) {
                        request.getHeaders().set("X-Correlation-Id", id);
                    }
                    return execution.execute(request, body);
                })
                .build();
    }
}
