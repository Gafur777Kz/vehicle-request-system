package kz.narxoz.vrs.handler;

import org.slf4j.MDC;

// любое тело ошибки: только эти три поля
public record ApiError(String code, String message, String correlationId) {

    // id уже выбран в CorrelationFilter, здесь только читаем. "missing" = фильтр не сработал
    public static String correlation() {
        String id = MDC.get(CorrelationFilter.MDC_KEY);
        return id == null || id.isBlank() ? "missing" : id;
    }
}
