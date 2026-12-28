package com.codechallenge.auth.account;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

public record Credentials(@NotEmpty @Email @Size(max = 254) String email, @NotEmpty @Size(max = 256) String password) {
    @Override
    public String toString() {
        return "Credentials[redacted]";
    }
}
