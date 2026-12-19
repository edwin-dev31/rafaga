package com.rafaga.backend.identity.infrastructure.web;

import com.rafaga.backend.identity.application.port.UserRegistration;
import com.rafaga.backend.identity.application.service.UserProfile;
import com.rafaga.backend.identity.application.service.UserService;
import com.rafaga.backend.identity.domain.model.UserStatus;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** SUPER_ADMIN endpoint for provisioning platform-scoped SUPER_ADMIN accounts without any tenant. */
@RestController
@RequestMapping("/api/admin/super-admins")
public class SuperAdminController {
    private final UserService userService;

    public SuperAdminController(UserService userService) {
        this.userService = userService;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public SuperAdminResponse register(@Valid @RequestBody CreateSuperAdminRequest request) {
        return SuperAdminResponse.from(userService.registerSuperAdmin(new UserRegistration(
                request.username(),
                request.firstName(),
                request.lastName(),
                request.email(),
                request.password())));
    }

    public record CreateSuperAdminRequest(
            @NotBlank String username,
            @NotBlank String firstName,
            @NotBlank String lastName,
            @Email @NotBlank String email,
            @NotBlank @Size(min = 8, max = 128) String password) {
    }

    public record SuperAdminResponse(
            String id,
            String username,
            String email,
            UserStatus status) {
        static SuperAdminResponse from(UserProfile profile) {
            return new SuperAdminResponse(
                    profile.id().toString(),
                    profile.username(),
                    profile.email(),
                    profile.status());
        }
    }
}
