package kz.narxoz.vrs.client;

import kz.narxoz.vrs.domain.DownstreamRejected;
import kz.narxoz.vrs.domain.DownstreamUnavailable;
import kz.narxoz.vrs.domain.NotificationPort;
import kz.narxoz.vrs.domain.VehicleRequestId;
import kz.narxoz.vrs.domain.VehicleRequestStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.util.Map;

// адаптер порта: POST /notifications в сервис диспетчера
// ровно одна попытка, без повторов. Ошибки Spring превращаются в ошибки домена
@Component
public class HttpNotificationClient implements NotificationPort {

    private final RestClient downstream;

    public HttpNotificationClient(RestClient downstream) {
        this.downstream = downstream;
    }

    // в теле только id и статусы: ни цели поездки, ни имени человека
    @Override
    public void statusChanged(VehicleRequestId id, VehicleRequestStatus from, VehicleRequestStatus to) {
        try {
            downstream.post()
                    .uri("/notifications")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("requestId", id.value(), "from", from.name(), "to", to.name()))
                    .retrieve()
                    .toBodilessEntity();
        } catch (RestClientResponseException e) {
            // сосед ответил 4xx или 5xx
            throw map(e.getStatusCode().value());
        } catch (ResourceAccessException e) {
            // ответа нет вообще: timeout или соединение не открылось
            throw new DownstreamUnavailable("downstream timeout");
        }
    }

    // 429 и 5xx - "попробуйте позже", остальные 4xx - "мы прислали плохой запрос"
    static RuntimeException map(int status) {
        if (status == 429 || status >= 500) {
            return new DownstreamUnavailable("downstream " + status);
        }
        return new DownstreamRejected("downstream " + status);
    }
}
