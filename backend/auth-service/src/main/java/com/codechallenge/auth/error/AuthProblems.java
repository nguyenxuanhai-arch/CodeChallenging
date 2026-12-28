package com.codechallenge.auth.error;

import java.util.Map;
import java.util.UUID;
import org.springframework.beans.TypeMismatchException;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(basePackages = "com.codechallenge.auth")
@Order(0)
class AuthProblems {
    @ExceptionHandler(Exception.class)
    ResponseEntity<?> handle(Exception ex) {
        AuthError e = ex instanceof AuthError auth
                ? auth
                : ex instanceof MethodArgumentNotValidException
                                || ex instanceof HttpMessageNotReadableException
                                || ex instanceof ServletRequestBindingException
                                || ex instanceof TypeMismatchException
                                || ex
                                        instanceof
                                        org.springframework.web.method.annotation.HandlerMethodValidationException
                        ? AuthError.invalid()
                        : ex instanceof org.springframework.dao.DataAccessException
                                ? AuthError.unavailable()
                                : new AuthError(500, "INTERNAL_ERROR");
        return ResponseEntity.status(e.status)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(Map.of(
                        "type",
                        "about:blank",
                        "status",
                        e.status,
                        "title",
                        e.getMessage(),
                        "code",
                        e.getMessage(),
                        "traceId",
                        java.util.Optional.ofNullable(org.slf4j.MDC.get("traceId"))
                                .orElseGet(() -> UUID.randomUUID().toString().replace("-", ""))));
    }
}
