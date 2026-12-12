package kz.narxoz.vrs.handler;

import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import kz.narxoz.vrs.config.PasswordChangeRequired;
import kz.narxoz.vrs.config.PasswordService;
import kz.narxoz.vrs.config.TokenService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

// логин: проверяем имя и BCrypt-хеш, выдаём JWT (срок из application.yaml)
// смена пароля: сначала проверяем старый пароль, потом пишем новый хеш
@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private static final Logger log = LoggerFactory.getLogger(AuthController.class);

    private final AuthenticationManager auth;
    private final TokenService tokens;
    private final PasswordService passwords;

    public AuthController(AuthenticationManager auth, TokenService tokens, PasswordService passwords) {
        this.auth = auth;
        this.tokens = tokens;
        this.passwords = passwords;
    }

    // неверный пароль -> BadCredentialsException -> ApiErrorHandler отдаёт 401
    @PostMapping("/login")
    @ApiResponse(responseCode = "200", description = "токен выдан",
            content = @Content(schema = @Schema(implementation = TokenResponse.class)))
    @ApiResponse(responseCode = "400", description = "VALIDATION - пустое имя или пароль",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED - bad username or password",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "403", description = "PASSWORD_CHANGE_REQUIRED - пароль временный, токена нет",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    public TokenResponse login(@Valid @RequestBody LoginRequest body) {
        Authentication user = auth.authenticate(
                UsernamePasswordAuthenticationToken.unauthenticated(body.username(), body.password()));
        if (passwords.mustChange(user.getName())) {
            throw new PasswordChangeRequired();
        }
        return new TokenResponse(tokens.issue(user), "Bearer", tokens.lifetime().toSeconds());
    }

    // токена тут ещё нет, поэтому личность подтверждаем старым (временным) паролем
    @PostMapping("/change-password")
    @ApiResponse(responseCode = "204", description = "пароль сменён, можно входить с новым")
    @ApiResponse(responseCode = "400", description = "VALIDATION - короткий новый пароль или такой же, как старый",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    @ApiResponse(responseCode = "401", description = "UNAUTHENTICATED - bad username or password",
            content = @Content(schema = @Schema(implementation = ApiError.class)))
    public ResponseEntity<?> changePassword(@Valid @RequestBody ChangePasswordRequest body) {
        Authentication user = auth.authenticate(
                UsernamePasswordAuthenticationToken.unauthenticated(body.username(), body.oldPassword()));
        if (body.newPassword().equals(body.oldPassword())) {
            return ResponseEntity.badRequest().body(new ApiError("VALIDATION",
                    "newPassword must differ from oldPassword", ApiError.correlation()));
        }
        passwords.change(user.getName(), body.newPassword());
        // в лог только имя, без паролей
        log.info("password changed for {}", user.getName());
        return ResponseEntity.noContent().build();
    }
}
