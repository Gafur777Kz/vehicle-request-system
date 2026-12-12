package kz.narxoz.vrs.config;

import com.jayway.jsonpath.JsonPath;
import kz.narxoz.vrs.client.DownstreamProperties;
import kz.narxoz.vrs.persistence.VehicleRequestJpa;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.net.URI;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// всё приложение на профиле dev с настоящим PostgreSQL и настоящим логином (пользователи из таблицы users)
// на 9090 никого нет: approve всё равно 200, уведомление диспетчеру просто не доходит
@SpringBootTest(classes = Application.class)
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class PlatformTest {

    private static final String URL = "/api/v1/vehicle-requests";

    @Autowired
    private DownstreamProperties downstream;

    @Autowired
    private MockMvc mvc;

    @Autowired
    private VehicleRequestJpa requests;

    @Autowired
    private JdbcTemplate jdbc;

    // учебные пароли из dev считаются уже сменёнными, временный пароль проверяет PasswordChangeTest
    @BeforeEach
    void passwordsAlreadyChanged() {
        jdbc.update("UPDATE users SET must_change_password = false");
    }

    // настоящий логин: POST /api/v1/auth/login -> "Bearer eyJ..."
    private String bearer(String username, String password) throws Exception {
        String body = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.expiresIn").value(900))
                .andReturn().getResponse().getContentAsString();
        return "Bearer " + JsonPath.read(body, "$.accessToken");
    }

    @Test
    void downstreamComesFromDevYaml() {
        assertEquals(URI.create("http://localhost:9090"), downstream.baseUrl());
        assertEquals(Duration.ofSeconds(2), downstream.timeout());
    }

    @Test
    void healthIsOpenWithoutToken() throws Exception {
        mvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }

    // наружу только health и info, остальные actuator-адреса не существуют -> 404
    @Test
    void onlyHealthAndInfoAreExposed() throws Exception {
        mvc.perform(get("/actuator/info")).andExpect(status().isOk());
        mvc.perform(get("/actuator/env")).andExpect(status().isNotFound());
        mvc.perform(get("/actuator/metrics")).andExpect(status().isNotFound());
        mvc.perform(get("/actuator/heapdump")).andExpect(status().isNotFound());
    }

    // пользователи в таблице users (Flyway V2 и V4): 6 сотрудников и 1 руководитель, пароль только BCrypt-хешем
    @Test
    void usersTableKeepsOnlyHashes() {
        assertEquals(7, jdbc.queryForObject("SELECT count(*) FROM users", Integer.class));
        assertEquals(6, jdbc.queryForObject("SELECT count(*) FROM users WHERE role = 'EMPLOYEE'", Integer.class));
        assertEquals(0, jdbc.queryForObject(
                "SELECT count(*) FROM users WHERE password_hash NOT LIKE '{bcrypt}%'", Integer.class));
        assertEquals("MANAGER", jdbc.queryForObject(
                "SELECT role FROM users WHERE username = 'manager'", String.class));
    }

    // сотрудник из V4 входит и работает так же, как employee
    @Test
    void extraEmployeeCanLogIn() throws Exception {
        String token = bearer("employee4", "employee-dev");
        mvc.perform(get("/api/me").header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("employee4"))
                .andExpect(jsonPath("$.authorities[0]").value("ROLE_EMPLOYEE"));
    }

    // неизвестный пользователь и неверный пароль - один и тот же 401
    @Test
    void badLoginIsTheSame401() throws Exception {
        mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"employee\",\"password\":\"wrong\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"))
                .andExpect(jsonPath("$.message").value("bad username or password"));

        mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"nobody\",\"password\":\"wrong\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("bad username or password"));
    }

    // весь путь: HTTP -> сервис -> PostgreSQL. Второй POST того же номера = 409, строка одна
    @Test
    void secondPostOfSameKeyIs409AndOneRowStays() throws Exception {
        jdbc.update("DELETE FROM vehicle_request");
        String token = bearer("employee", "employee-dev");
        String body = "{\"businessKey\":\"VR-2001\",\"purpose\":\"Поездка в аэропорт\"}";

        mvc.perform(post(URL).header("Authorization", token).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated());
        mvc.perform(post(URL).header("Authorization", token).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DUPLICATE"));

        assertEquals(1, requests.count("VR-2001"));
    }

    // путь проверяющего: сотрудник создаёт и отправляет, approve -> 403 и статус не меняется,
    // руководитель согласует -> APPROVED
    @Test
    void employeeGets403AndManagerApproves() throws Exception {
        jdbc.update("DELETE FROM vehicle_request");
        String employee = bearer("employee", "employee-dev");
        String manager = bearer("manager", "manager-dev");

        String created = mvc.perform(post(URL).header("Authorization", employee)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"businessKey\":\"VR-3001\",\"purpose\":\"Поездка в аэропорт\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(created, "$.id");

        mvc.perform(post(URL + "/" + id + "/submit").header("Authorization", employee))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUBMITTED"));

        mvc.perform(post(URL + "/" + id + "/approve").header("Authorization", employee))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mvc.perform(get(URL + "/" + id).header("Authorization", employee))
                .andExpect(jsonPath("$.status").value("SUBMITTED"));

        mvc.perform(post(URL + "/" + id + "/approve").header("Authorization", manager))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"));
    }

    // руководитель, но правило статусов не пускает: DRAFT нельзя сразу согласовать
    @Test
    void managerCannotApproveDraft() throws Exception {
        jdbc.update("DELETE FROM vehicle_request");
        String manager = bearer("manager", "manager-dev");

        String created = mvc.perform(post(URL).header("Authorization", manager)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"businessKey\":\"VR-3002\",\"purpose\":\"Поездка в аэропорт\"}"))
                .andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(created, "$.id");

        mvc.perform(post(URL + "/" + id + "/approve").header("Authorization", manager))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TRANSITION_NOT_ALLOWED"));
        mvc.perform(get(URL + "/" + id).header("Authorization", manager))
                .andExpect(jsonPath("$.status").value("DRAFT"));
    }
}
