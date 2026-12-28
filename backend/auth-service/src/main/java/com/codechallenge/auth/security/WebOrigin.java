package com.codechallenge.auth.security;

import com.codechallenge.auth.error.AuthError;
import org.springframework.core.env.Environment;

public final class WebOrigin {
    private WebOrigin() {}

    public static String read(Environment env) {
        String value = env.getProperty("auth.origin", "");
        if (!value.matches("https://[a-zA-Z0-9.-]+(:[0-9]{1,5})?")) throw AuthError.unavailable();
        return value;
    }
}
