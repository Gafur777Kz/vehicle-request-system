package kz.narxoz.vrs.config;

import kz.narxoz.vrs.domain.DownstreamRejected;
import kz.narxoz.vrs.domain.DownstreamUnavailable;
import kz.narxoz.vrs.domain.NotificationPort;
import kz.narxoz.vrs.domain.TransitionNotAllowed;
import kz.narxoz.vrs.domain.VehicleRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.UUID;

import static kz.narxoz.vrs.domain.VehicleRequestStatus.APPROVED;
import static kz.narxoz.vrs.domain.VehicleRequestStatus.SUBMITTED;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

// колонка README "side effect after commit": настоящий PostgreSQL, диспетчер замокан
@SpringBootTest(classes = Application.class)
@ActiveProfiles("dev")
@WithMockUser(username = "manager", roles = "MANAGER")
class ApproveNotificationTest {

    @Autowired
    private VehicleRequestService service;

    @Autowired
    private JdbcTemplate jdbc;

    @MockitoBean
    private NotificationPort notifications;

    @BeforeEach
    void empty() {
        jdbc.update("DELETE FROM vehicle_request");
    }

    private UUID submitted(String key) {
        VehicleRequest created = service.create(key, "Поездка в аэропорт");
        UUID id = UUID.fromString(created.id().value());
        service.submit(id, "employee");
        return id;
    }

    private String statusInDb(UUID id) {
        return jdbc.queryForObject("SELECT status FROM vehicle_request WHERE id = ?", String.class, id);
    }

    // диспетчер недоступен (503 / timeout): заявка всё равно APPROVED, второй approve диспетчеру не пишет
    @Test
    void dispatcherDownKeepsApproved() {
        UUID id = submitted("VR-6001");
        doThrow(new DownstreamUnavailable("downstream 503")).when(notifications).statusChanged(any(), any(), any());

        assertEquals(APPROVED, service.approve(id, "manager").status());
        assertEquals("APPROVED", statusInDb(id));
        verify(notifications, times(1)).statusChanged(any(), eq(SUBMITTED), eq(APPROVED));

        assertEquals(APPROVED, service.approve(id, "manager").status());
        verify(notifications, times(1)).statusChanged(any(), any(), any());
    }

    // диспетчер ответил 400: тоже остаёмся на APPROVED, тоже один вызов
    @Test
    void dispatcherRejectsKeepsApproved() {
        UUID id = submitted("VR-6002");
        doThrow(new DownstreamRejected("downstream 400")).when(notifications).statusChanged(any(), any(), any());

        assertEquals(APPROVED, service.approve(id, "manager").status());
        assertEquals("APPROVED", statusInDb(id));

        service.approve(id, "manager");
        verify(notifications, times(1)).statusChanged(any(), any(), any());
    }

    // переход запрещён (DRAFT -> APPROVED): commit не было, значит и уведомления нет
    @Test
    void forbiddenApproveDoesNotNotify() {
        VehicleRequest draft = service.create("VR-6003", "Поездка в аэропорт");
        UUID id = UUID.fromString(draft.id().value());

        assertThrows(TransitionNotAllowed.class, () -> service.approve(id, "manager"));
        assertEquals("DRAFT", statusInDb(id));
        verifyNoInteractions(notifications);
    }
}
