package kz.narxoz.vrs.client;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.net.URI;
import java.time.Duration;

// app.downstream.* из yaml: адрес сервиса диспетчера и timeout на подключение и на ответ
@ConfigurationProperties(prefix = "app.downstream")
public record DownstreamProperties(URI baseUrl, Duration timeout) {
}
