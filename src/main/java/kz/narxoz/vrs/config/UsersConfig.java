package kz.narxoz.vrs.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.provisioning.JdbcUserDetailsManager;

import javax.sql.DataSource;

// пользователи берутся из таблицы users (Flyway V2), в коде ни имён, ни паролей нет
@Configuration
public class UsersConfig {

    // BCrypt: в базе лежит хеш вида {bcrypt}$2a$10$..., а не сам пароль
    @Bean
    public PasswordEncoder passwordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }

    // ищет пользователя в PostgreSQL. Роль в таблице без ROLE_, Spring нужна с ROLE_
    @Bean
    public UserDetailsService users(DataSource dataSource) {
        JdbcUserDetailsManager users = new JdbcUserDetailsManager(dataSource);
        users.setUsersByUsernameQuery(
                "select username, password_hash, true from users where username = ?");
        users.setAuthoritiesByUsernameQuery(
                "select username, 'ROLE_' || role from users where username = ?");
        return users;
    }

    // "найди пользователя и сравни хеш пароля" - его вызывает AuthController
    @Bean
    public AuthenticationManager authenticationManager(UserDetailsService users, PasswordEncoder encoder) {
        DaoAuthenticationProvider provider = new DaoAuthenticationProvider();
        provider.setUserDetailsService(users);
        provider.setPasswordEncoder(encoder);
        return new ProviderManager(provider);
    }
}
