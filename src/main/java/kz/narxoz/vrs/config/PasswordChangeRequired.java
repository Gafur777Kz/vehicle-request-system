package kz.narxoz.vrs.config;

// пароль верный, но он временный: токен не выдаём, пока пользователь его не сменит
public class PasswordChangeRequired extends RuntimeException {

    public PasswordChangeRequired() {
        super("change your temporary password first");
    }
}
