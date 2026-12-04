package kz.narxoz.vrs.client;

import com.sun.net.httpserver.HttpServer;
import kz.narxoz.vrs.domain.DownstreamRejected;
import kz.narxoz.vrs.domain.DownstreamUnavailable;
import kz.narxoz.vrs.domain.VehicleRequestId;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static kz.narxoz.vrs.domain.VehicleRequestStatus.APPROVED;
import static kz.narxoz.vrs.domain.VehicleRequestStatus.SUBMITTED;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

// настоящий сокет: JDK HttpServer на 127.0.0.1, без Spring и без PostgreSQL
class HttpNotificationClientTest {

    private final AtomicInteger calls = new AtomicInteger();
    private final AtomicReference<String> correlationSeen = new AtomicReference<>();

    // сервис диспетчера: ждёт sleepMillis и отвечает status
    private HttpServer dispatcher(int status, long sleepMillis) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/notifications", exchange -> {
            calls.incrementAndGet();
            correlationSeen.set(exchange.getRequestHeaders().getFirst("X-Correlation-Id"));
            try {
                Thread.sleep(sleepMillis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            exchange.sendResponseHeaders(status, -1);
            exchange.close();
        });
        server.start();
        return server;
    }

    // клиент собирается так же, как в приложении, но с RestClient.builder() и своим timeout
    private HttpNotificationClient client(HttpServer server, Duration timeout) {
        URI base = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
        RestClient rest = DownstreamClientConfig.downstream(RestClient.builder(), new DownstreamProperties(base, timeout));
        return new HttpNotificationClient(rest);
    }

    @AfterEach
    void clearMdc() {
        MDC.clear();
    }

    // диспетчер думает 1 секунду, мы ждём 200ms -> "недоступен", и не ждём всю секунду
    @Test
    void slowDispatcherIsUnavailableAfter200ms() throws IOException {
        HttpServer server = dispatcher(204, 1000);
        try {
            HttpNotificationClient client = client(server, Duration.ofMillis(200));
            long start = System.nanoTime();

            assertThrows(DownstreamUnavailable.class,
                    () -> client.statusChanged(VehicleRequestId.newId(), SUBMITTED, APPROVED));

            long tookMillis = (System.nanoTime() - start) / 1_000_000;
            assertTrue(tookMillis < 1000, "client waited " + tookMillis + "ms");
        } finally {
            server.stop(0);
        }
    }

    // 503 сразу: "недоступен", и POST ушёл ровно один раз (без повторов)
    @Test
    void status503IsUnavailableAndPostedOnce() throws IOException {
        HttpServer server = dispatcher(503, 0);
        try {
            HttpNotificationClient client = client(server, Duration.ofSeconds(2));

            assertThrows(DownstreamUnavailable.class,
                    () -> client.statusChanged(VehicleRequestId.newId(), SUBMITTED, APPROVED));
            assertEquals(1, calls.get());
        } finally {
            server.stop(0);
        }
    }

    // 429 тоже "попробуйте позже"
    @Test
    void status429IsUnavailable() throws IOException {
        HttpServer server = dispatcher(429, 0);
        try {
            HttpNotificationClient client = client(server, Duration.ofSeconds(2));

            assertThrows(DownstreamUnavailable.class,
                    () -> client.statusChanged(VehicleRequestId.newId(), SUBMITTED, APPROVED));
            assertEquals(1, calls.get());
        } finally {
            server.stop(0);
        }
    }

    // 400: "мы прислали плохой запрос" - другой тип ошибки, тоже один POST
    @Test
    void status400IsRejectedAndPostedOnce() throws IOException {
        HttpServer server = dispatcher(400, 0);
        try {
            HttpNotificationClient client = client(server, Duration.ofSeconds(2));

            assertThrows(DownstreamRejected.class,
                    () -> client.statusChanged(VehicleRequestId.newId(), SUBMITTED, APPROVED));
            assertEquals(1, calls.get());
        } finally {
            server.stop(0);
        }
    }

    // наш correlationId уходит соседу в заголовке
    @Test
    void correlationIdGoesToDispatcher() throws IOException {
        HttpServer server = dispatcher(204, 0);
        try {
            MDC.put("correlationId", "vrs-4421");

            client(server, Duration.ofSeconds(2)).statusChanged(VehicleRequestId.newId(), SUBMITTED, APPROVED);

            assertEquals("vrs-4421", correlationSeen.get());
            assertEquals(1, calls.get());
        } finally {
            server.stop(0);
        }
    }
}
