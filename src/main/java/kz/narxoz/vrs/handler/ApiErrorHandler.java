package kz.narxoz.vrs.handler;

import kz.narxoz.vrs.config.PasswordChangeRequired;
import kz.narxoz.vrs.domain.DuplicateVehicleRequest;
import kz.narxoz.vrs.domain.TransitionNotAllowed;
import kz.narxoz.vrs.domain.VehicleRequestNotFound;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

// одно место, где исключение превращается в статус и ApiError
@RestControllerAdvice
public class ApiErrorHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiErrorHandler.class);

    // 400: пустое поле или слишком длинное, например "purpose must not be blank"
    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<ApiError> invalidBody(MethodArgumentNotValidException e) {
        var field = e.getBindingResult().getFieldErrors().get(0);
        return error(HttpStatus.BAD_REQUEST, "VALIDATION", field.getField() + " " + field.getDefaultMessage());
    }

    // 400: в пути не UUID (например номер VR-1042 вместо id)
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ResponseEntity<ApiError> badId() {
        return error(HttpStatus.BAD_REQUEST, "VALIDATION", "id must be a UUID");
    }

    // 400: тело не JSON
    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ApiError> notJson() {
        return error(HttpStatus.BAD_REQUEST, "VALIDATION", "body must be JSON");
    }

    // 404: UUID нормальный, но такой заявки нет
    @ExceptionHandler(VehicleRequestNotFound.class)
    ResponseEntity<ApiError> notFound() {
        return error(HttpStatus.NOT_FOUND, "NOT_FOUND", "vehicle request not found");
    }

    // 404: такого адреса нет (например закрытый /actuator/env)
    @ExceptionHandler(NoResourceFoundException.class)
    ResponseEntity<ApiError> noPath() {
        return error(HttpStatus.NOT_FOUND, "NOT_FOUND", "path not found");
    }

    // 409: номер заявки уже есть, первая заявка остаётся
    @ExceptionHandler(DuplicateVehicleRequest.class)
    ResponseEntity<ApiError> duplicate() {
        return error(HttpStatus.CONFLICT, "DUPLICATE", "vehicle request with this business key already exists");
    }

    // 409: правило статусов запрещает переход, например согласовать DRAFT. Строка не меняется
    @ExceptionHandler(TransitionNotAllowed.class)
    ResponseEntity<ApiError> badTransition(TransitionNotAllowed e) {
        return error(HttpStatus.CONFLICT, "TRANSITION_NOT_ALLOWED", e.getMessage());
    }

    // 401 на логине: неизвестный пользователь и неверный пароль - один и тот же ответ
    @ExceptionHandler(AuthenticationException.class)
    ResponseEntity<ApiError> badLogin() {
        return error(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "bad username or password");
    }

    // 403 на логине: пароль верный, но временный. Токен не выдаём, сначала смена пароля
    @ExceptionHandler(PasswordChangeRequired.class)
    ResponseEntity<ApiError> temporaryPassword(PasswordChangeRequired e) {
        return error(HttpStatus.FORBIDDEN, "PASSWORD_CHANGE_REQUIRED", e.getMessage());
    }

    // 403 от @PreAuthorize на сервисе (второй замок, если URL-правило забыли)
    @ExceptionHandler(AccessDeniedException.class)
    ResponseEntity<ApiError> wrongRole() {
        return error(HttpStatus.FORBIDDEN, "FORBIDDEN", "not allowed for your role");
    }

    // 405: например PUT, которого у нас нет
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    ResponseEntity<ApiError> wrongMethod() {
        return error(HttpStatus.METHOD_NOT_ALLOWED, "METHOD_NOT_ALLOWED", "method not allowed");
    }

    // 415: Content-Type не application/json
    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    ResponseEntity<ApiError> wrongType() {
        return error(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "UNSUPPORTED", "content type must be application/json");
    }

    // 500: всё остальное. Текст исключения только в лог, клиенту нет
    @ExceptionHandler(Exception.class)
    ResponseEntity<ApiError> unexpected(Exception e) {
        // correlationId попадает в строку лога из MDC (шаблон в application.yaml)
        log.error("unexpected error", e);
        return error(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL", "unexpected error");
    }

    private ResponseEntity<ApiError> error(HttpStatus status, String code, String message) {
        return ResponseEntity.status(status).body(new ApiError(code, message, ApiError.correlation()));
    }
}
