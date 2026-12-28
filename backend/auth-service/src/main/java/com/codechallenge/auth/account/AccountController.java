package com.codechallenge.auth.account;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
class AccountController {
    private final AccountService accounts;

    record EmailInput(@NotEmpty @Email @Size(max = 254) String email) {
        @Override
        public String toString() {
            return "EmailInput[redacted]";
        }
    }

    record Verify(@NotEmpty @Size(max = 512) String proof) {
        @Override
        public String toString() {
            return "Verify[redacted]";
        }
    }

    record Reset(@NotEmpty @Size(max = 512) String proof, @NotEmpty @Size(max = 256) String newPassword) {
        @Override
        public String toString() {
            return "Reset[redacted]";
        }
    }

    record Change(@NotEmpty @Size(max = 256) String currentPassword, @NotEmpty @Size(max = 256) String newPassword) {
        @Override
        public String toString() {
            return "Change[redacted]";
        }
    }

    @PostMapping("/registrations")
    @ResponseStatus(HttpStatus.ACCEPTED)
    Map<String, String> register(@Valid @RequestBody Credentials body) {
        accounts.register(body.email(), body.password());
        return Map.of("status", "ACCEPTED");
    }

    @PostMapping("/password-resets")
    @ResponseStatus(HttpStatus.ACCEPTED)
    Map<String, String> reset(@Valid @RequestBody EmailInput body) {
        accounts.reset(body.email());
        return Map.of("status", "ACCEPTED");
    }

    @PostMapping("/email-verifications")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void verify(@Valid @RequestBody Verify body) {
        accounts.confirm(body.proof(), null);
    }

    @PostMapping("/password-reset-confirmations")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void confirm(@Valid @RequestBody Reset body) {
        accounts.confirm(body.proof(), body.newPassword());
    }

    @PostMapping("/password-changes")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void change(
            @RequestHeader(value = "Authorization", required = false) String bearer, @Valid @RequestBody Change body) {
        accounts.change(bearer, body.currentPassword(), body.newPassword());
    }
}
