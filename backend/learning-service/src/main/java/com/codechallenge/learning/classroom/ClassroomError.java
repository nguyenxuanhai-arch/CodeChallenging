package com.codechallenge.learning.classroom;

import org.springframework.http.HttpStatus;

final class ClassroomError extends RuntimeException {
    final HttpStatus status;
    final String code;

    ClassroomError(HttpStatus status, String code) {
        super(code);
        this.status = status;
        this.code = code;
    }

    static ClassroomError unauthorized() {
        return new ClassroomError(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED");
    }

    static ClassroomError forbidden() {
        return new ClassroomError(HttpStatus.FORBIDDEN, "FORBIDDEN");
    }

    static ClassroomError missing() {
        return new ClassroomError(HttpStatus.NOT_FOUND, "NOT_FOUND");
    }

    static ClassroomError unavailable() {
        return new ClassroomError(HttpStatus.SERVICE_UNAVAILABLE, "DEPENDENCY_UNAVAILABLE");
    }

    static ClassroomError invalid() {
        return new ClassroomError(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_INPUT");
    }

    static ClassroomError conflict(String code) {
        return new ClassroomError(HttpStatus.CONFLICT, code);
    }
}
