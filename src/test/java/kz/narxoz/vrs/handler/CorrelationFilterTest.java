package kz.narxoz.vrs.handler;

import com.jayway.jsonpath.JsonPath;
import kz.narxoz.vrs.config.Application;
import kz.narxoz.vrs.config.SecurityConfig;
import kz.narxoz.vrs.config.VehicleRequestService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// один correlationId на запрос: заголовок ответа = поле в теле ошибки, в том числе у 401 и 403
@WebMvcTest(VehicleRequestController.class)
@ContextConfiguration(classes = Application.class)
@Import({SecurityConfig.class, CorrelationFilter.class})
class CorrelationFilterTest {

    private static final String URL = "/api/v1/vehicle-requests/";

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private VehicleRequestService service;

    @MockitoBean
    private JwtDecoder jwtDecoder;

    private static RequestPostProcessor employee() {
        return jwt().jwt(j -> j.subject("employee")).authorities(new SimpleGrantedAuthority("ROLE_EMPLOYEE"));
    }

    private static String bodyId(MockHttpServletResponse response) throws Exception {
        return JsonPath.read(response.getContentAsString(), "$.correlationId");
    }

    // наш id с префиксом продукта возвращается как есть
    @Test
    void productIdComesBack() throws Exception {
        mvc.perform(get(URL + "VR-1042").with(employee()).header("X-Correlation-Id", "vrs-4421"))
                .andExpect(status().isBadRequest())
                .andExpect(header().string("X-Correlation-Id", "vrs-4421"))
                .andExpect(jsonPath("$.correlationId").value("vrs-4421"));
    }

    // без заголовка: один новый UUID и в заголовке, и в теле
    @Test
    void noHeaderGetsOneUuid() throws Exception {
        MockHttpServletResponse response = mvc.perform(get(URL + "VR-1042").with(employee()))
                .andExpect(status().isBadRequest())
                .andReturn().getResponse();

        String id = response.getHeader("X-Correlation-Id");
        UUID.fromString(id);   // это UUID, иначе исключение
        assertEquals(id, bodyId(response));
    }

    // 65 символов - слишком длинный, заменяется. Заголовок и тело совпадают
    @Test
    void longHeaderIsReplaced() throws Exception {
        String tooLong = "a".repeat(65);

        MockHttpServletResponse response = mvc.perform(get(URL + "VR-1042").with(employee())
                        .header("X-Correlation-Id", tooLong))
                .andReturn().getResponse();

        String id = response.getHeader("X-Correlation-Id");
        assertNotEquals(tooLong, id);
        assertEquals(36, id.length());
        assertEquals(id, bodyId(response));
    }

    // пробел внутри - тоже новый UUID
    @Test
    void headerWithSpaceIsReplaced() throws Exception {
        MockHttpServletResponse response = mvc.perform(get(URL + "VR-1042").with(employee())
                        .header("X-Correlation-Id", "vrs 4421"))
                .andReturn().getResponse();

        String id = response.getHeader("X-Correlation-Id");
        assertNotEquals("vrs 4421", id);
        assertEquals(id, bodyId(response));
    }

    // 401 пишется в фильтре Security, но id тот же, второго не появляется
    @Test
    void unauthorizedUsesTheSameId() throws Exception {
        mvc.perform(get(URL + UUID.randomUUID()).header("X-Correlation-Id", "vrs-4421"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("X-Correlation-Id", "vrs-4421"))
                .andExpect(jsonPath("$.correlationId").value("vrs-4421"));
    }

    // 401 без заголовка: UUID из фильтра и в заголовке, и в теле
    @Test
    void unauthorizedWithoutHeaderUsesFilterUuid() throws Exception {
        MockHttpServletResponse response = mvc.perform(get(URL + UUID.randomUUID()))
                .andExpect(status().isUnauthorized())
                .andReturn().getResponse();

        assertEquals(response.getHeader("X-Correlation-Id"), bodyId(response));
    }

    // 403 тоже читает id из фильтра
    @Test
    void forbiddenUsesTheSameId() throws Exception {
        mvc.perform(post(URL + UUID.randomUUID() + "/approve").with(employee())
                        .header("X-Correlation-Id", "vrs-4421"))
                .andExpect(status().isForbidden())
                .andExpect(header().string("X-Correlation-Id", "vrs-4421"))
                .andExpect(jsonPath("$.correlationId").value("vrs-4421"));
    }
}
