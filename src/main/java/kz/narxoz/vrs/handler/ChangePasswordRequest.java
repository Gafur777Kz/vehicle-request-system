package kz.narxoz.vrs.handler;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

// тело POST /api/v1/auth/change-password. BCrypt берёт только первые 72 байта, поэтому max 72
public record ChangePasswordRequest(
        @NotBlank(message = "must not be blank") String username,
        @NotBlank(message = "must not be blank") String oldPassword,
        @NotBlank(message = "must not be blank")
        @Size(min = 8, max = 72, message = "must be 8 to 72 characters") String newPassword) {
}
