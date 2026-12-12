package kz.narxoz.vrs.config;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

// временный пароль и его смена. В таблицу users пишем только BCrypt-хеш
@Service
public class PasswordService {

    private final JdbcTemplate jdbc;
    private final PasswordEncoder encoder;

    public PasswordService(JdbcTemplate jdbc, PasswordEncoder encoder) {
        this.jdbc = jdbc;
        this.encoder = encoder;
    }

    // true - пользователь ещё не сменил временный пароль
    public boolean mustChange(String username) {
        Boolean flag = jdbc.queryForObject(
                "select must_change_password from users where username = ?", Boolean.class, username);
        return Boolean.TRUE.equals(flag);
    }

    // новый хеш вида {bcrypt}$2a$10$..., флаг снимаем
    public void change(String username, String newPassword) {
        jdbc.update("update users set password_hash = ?, must_change_password = false where username = ?",
                encoder.encode(newPassword), username);
    }
}
