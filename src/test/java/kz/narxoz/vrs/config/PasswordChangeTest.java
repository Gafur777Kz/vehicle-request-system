package kz.narxoz.vrs.config;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// временный пароль на настоящем PostgreSQL: до смены токена нет, после смены работает только новый пароль
// после каждого теста возвращаем employee старый хеш, чтобы другие тесты могли войти
@SpringBootTest(classes = Application.class)
@AutoConfigureMockMvc
@ActiveProfiles("dev")
class PasswordChangeTest {

    private static final String NEW_PASSWORD = "employee-new-2026";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    private String originalHash;

    @BeforeEach
    void temporaryPassword() {
        originalHash = hash();
        jdbc.update("UPDATE users SET must_change_password = true WHERE username = 'employee'");
    }

    @AfterEach
    void restore() {
        jdbc.update("UPDATE users SET password_hash = ?, must_change_password = false WHERE username = 'employee'",
                originalHash);
    }

    private String hash() {
        return jdbc.queryForObject("SELECT password_hash FROM users WHERE username = 'employee'", String.class);
    }

    private ResultActions login(String password) throws Exception {
        return mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"employee\",\"password\":\"" + password + "\"}"));
    }

    private ResultActions change(String oldPassword, String newPassword) throws Exception {
        return mvc.perform(post("/api/v1/auth/change-password").contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"employee\",\"oldPassword\":\"" + oldPassword
                        + "\",\"newPassword\":\"" + newPassword + "\"}"));
    }

    // пароль верный, но временный: 403 и никакого токена
    @Test
    void temporaryPasswordGivesNoToken() throws Exception {
        login("employee-dev")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PASSWORD_CHANGE_REQUIRED"))
                .andExpect(jsonPath("$.accessToken").doesNotExist());
    }

    // после смены: новый пароль даёт токен, старый - 401, в базе новый BCrypt-хеш и флаг снят
    @Test
    void afterChangeOnlyNewPasswordWorks() throws Exception {
        change("employee-dev", NEW_PASSWORD).andExpect(status().isNoContent());

        login(NEW_PASSWORD)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tokenType").value("Bearer"));
        login("employee-dev")
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("bad username or password"));

        String newHash = hash();
        assertTrue(newHash.startsWith("{bcrypt}"));
        assertFalse(newHash.contains(NEW_PASSWORD));
        assertEquals(false, jdbc.queryForObject(
                "SELECT must_change_password FROM users WHERE username = 'employee'", Boolean.class));
    }

    // неверный старый пароль: тот же 401, хеш не меняется
    @Test
    void wrongOldPasswordIs401AndHashStays() throws Exception {
        change("wrong-password", NEW_PASSWORD)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));

        assertEquals(originalHash, hash());
    }

    // короткий новый пароль: 400 VALIDATION с именем поля
    @Test
    void shortNewPasswordIs400() throws Exception {
        change("employee-dev", "short")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION"))
                .andExpect(jsonPath("$.message").value("newPassword must be 8 to 72 characters"));

        assertEquals(originalHash, hash());
    }

    // новый пароль такой же, как старый: 400, флаг остаётся
    @Test
    void samePasswordIs400() throws Exception {
        change("employee-dev", "employee-dev")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION"));

        login("employee-dev").andExpect(status().isForbidden());
    }
}
