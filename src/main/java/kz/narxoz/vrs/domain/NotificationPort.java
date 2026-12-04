package kz.narxoz.vrs.domain;

// исходящий порт: уведомить диспетчера о смене статуса. Реализация с HTTP лежит в client
// бросает DownstreamUnavailable или DownstreamRejected, Spring-исключения сюда не доходят
public interface NotificationPort {

    void statusChanged(VehicleRequestId id, VehicleRequestStatus from, VehicleRequestStatus to);
}
