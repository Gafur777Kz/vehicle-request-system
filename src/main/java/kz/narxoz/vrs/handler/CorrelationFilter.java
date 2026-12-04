package kz.narxoz.vrs.handler;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;

// самый первый фильтр, раньше Spring Security: выбирает ОДИН correlationId на весь запрос
// дальше его читают: ответ (заголовок), тело ошибки, 401/403, исходящий POST и строка лога
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class CorrelationFilter extends OncePerRequestFilter {

    public static final String HEADER = "X-Correlation-Id";
    public static final String MDC_KEY = "correlationId";

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String id = clean(request.getHeader(HEADER));
        response.setHeader(HEADER, id);
        MDC.put(MDC_KEY, id);
        try {
            chain.doFilter(request, response);
        } finally {
            MDC.clear();
        }
    }

    // пустой, длиннее 64 символов или с пробелом -> берём новый UUID
    static String clean(String raw) {
        if (raw == null || raw.isBlank() || raw.length() > 64) {
            return UUID.randomUUID().toString();
        }
        if (raw.chars().anyMatch(Character::isWhitespace)) {
            return UUID.randomUUID().toString();
        }
        return raw;
    }
}
