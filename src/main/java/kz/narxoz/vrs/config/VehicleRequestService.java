package kz.narxoz.vrs.config;

import kz.narxoz.vrs.domain.DownstreamRejected;
import kz.narxoz.vrs.domain.DownstreamUnavailable;
import kz.narxoz.vrs.domain.DuplicateVehicleRequest;
import kz.narxoz.vrs.domain.NotificationPort;
import kz.narxoz.vrs.domain.Rule;
import kz.narxoz.vrs.domain.VehicleRequest;
import kz.narxoz.vrs.domain.VehicleRequestId;
import kz.narxoz.vrs.domain.VehicleRequestNotFound;
import kz.narxoz.vrs.domain.VehicleRequestStatus;
import kz.narxoz.vrs.persistence.VehicleRequestEntity;
import kz.narxoz.vrs.persistence.VehicleRequestJpa;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.UUID;

@Service
public class VehicleRequestService {

    private static final Logger log = LoggerFactory.getLogger(VehicleRequestService.class);

    private final Rule rules;
    private final NotificationPort notifications;
    private final VehicleRequestJpa requests;

    public VehicleRequestService(Rule rules, NotificationPort notifications, VehicleRequestJpa requests) {
        this.rules = rules;
        this.notifications = notifications;
        this.requests = requests;
    }

    // только правила из domain (Lab 1-2). Уведомление теперь уходит после commit, см. approve
    public VehicleRequestStatus move(VehicleRequestId id, VehicleRequestStatus from, VehicleRequestStatus to) {
        rules.check(from, to);
        return to;
    }

    // одна транзакция на вызов: второй register с тем же номером падает, первая заявка остаётся
    @Transactional
    public void register(VehicleRequestId id, String number, String purpose) {
        if (number == null || number.isBlank()) {
            throw new IllegalArgumentException("Номер заявки не может быть пустым");
        }
        try {
            requests.insert(toEntity(id, number, VehicleRequestStatus.DRAFT, purpose));
            requests.flush();
        } catch (DataIntegrityViolationException e) {
            throw new DuplicateVehicleRequest(number);
        }
    }

    // POST: новая заявка всегда начинается с DRAFT, дубль номера -> DuplicateVehicleRequest
    // @Transactional здесь, потому что register вызывается изнутри класса (мимо прокси)
    @Transactional
    public VehicleRequest create(String number, String purpose) {
        VehicleRequestId id = VehicleRequestId.newId();
        register(id, number, purpose);
        return new VehicleRequest(id, number, VehicleRequestStatus.DRAFT, purpose);
    }

    // GET: только читает, ничего не меняет
    @Transactional(readOnly = true)
    public VehicleRequest get(UUID id) {
        return toDomain(load(id));
    }

    // отправить на согласование: DRAFT -> SUBMITTED, могут обе роли
    @Transactional
    public VehicleRequest submit(UUID id, String actor) {
        return changeStatus(load(id), VehicleRequestStatus.SUBMITTED, actor);
    }

    // согласовать: SUBMITTED -> APPROVED, только MANAGER (второй замок после URL-правила)
    // уведомление диспетчеру - побочное действие ПОСЛЕ commit (README, раздел Downstream)
    @PreAuthorize("hasRole('MANAGER')")
    @Transactional
    public VehicleRequest approve(UUID id, String actor) {
        VehicleRequestEntity row = load(id);
        VehicleRequestStatus from = VehicleRequestStatus.valueOf(row.getStatus());
        if (from == VehicleRequestStatus.APPROVED) {
            // повторный approve: заявка уже согласована, диспетчеру второй раз не пишем
            return toDomain(row);
        }
        VehicleRequest approved = changeStatus(row, VehicleRequestStatus.APPROVED, actor);
        afterCommit(() -> notifyDispatcher(approved.id(), from, VehicleRequestStatus.APPROVED));
        return approved;
    }

    // одна попытка. Диспетчер не ответил или отказал -> заявка всё равно APPROVED, клиент получает 200
    private void notifyDispatcher(VehicleRequestId id, VehicleRequestStatus from, VehicleRequestStatus to) {
        try {
            notifications.statusChanged(id, from, to);
        } catch (DownstreamUnavailable | DownstreamRejected e) {
            // в строке только id заявки и статусы, correlationId добавляет шаблон лога
            log.info("dispatcher not notified, request {} {} -> {}: {}", id.value(), from, to, e.getMessage());
        }
    }

    // код запустится только после успешного commit. Откат -> уведомления нет
    private void afterCommit(Runnable action) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                action.run();
            }
        });
    }

    private VehicleRequestEntity load(UUID id) {
        VehicleRequestEntity row = requests.find(id);
        if (row == null) {
            throw new VehicleRequestNotFound(id.toString());
        }
        return row;
    }

    // сначала правила из domain (Lab 1-2), потом новый статус в строку. Запрещено -> строка не меняется
    private VehicleRequest changeStatus(VehicleRequestEntity row, VehicleRequestStatus to, String actor) {
        VehicleRequestStatus from = VehicleRequestStatus.valueOf(row.getStatus());
        move(new VehicleRequestId(row.getId().toString()), from, to);
        row.setStatus(to.name());
        log.info("vehicle request {} {} -> {} by {}", row.getBusinessKey(), from, to, actor);
        return toDomain(row);
    }

    private VehicleRequest toDomain(VehicleRequestEntity row) {
        return new VehicleRequest(new VehicleRequestId(row.getId().toString()), row.getBusinessKey(),
                VehicleRequestStatus.valueOf(row.getStatus()), row.getPurpose());
    }

    // одна транзакция, два insert с одним номером -> второй падает, откатывается всё (count = 0)
    @Transactional
    public void insertTwice(String number) {
        requests.insert(toEntity(VehicleRequestId.newId(), number, VehicleRequestStatus.DRAFT, "Поездка в аэропорт"));
        try {
            requests.insert(toEntity(VehicleRequestId.newId(), number, VehicleRequestStatus.DRAFT, "Ещё раз"));
            requests.flush();
        } catch (DataIntegrityViolationException e) {
            throw new DuplicateVehicleRequest(number);
        }
    }

    private VehicleRequestEntity toEntity(VehicleRequestId id, String number,
                                          VehicleRequestStatus status, String purpose) {
        VehicleRequestEntity row = new VehicleRequestEntity();
        row.setId(UUID.fromString(id.value()));
        row.setBusinessKey(number);
        row.setStatus(status.name());
        row.setPurpose(purpose);
        return row;
    }
}
