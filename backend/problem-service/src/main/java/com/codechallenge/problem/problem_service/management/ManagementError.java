package com.codechallenge.problem.problem_service.management;

final class ManagementError extends RuntimeException {
    final int status;

    ManagementError(int status, String code) {
        super(code);
        this.status = status;
    }

    static void require(boolean valid, String code) {
        if (!valid) throw new ManagementError(422, code);
    }

    static void conflict(boolean valid) {
        if (!valid) throw new ManagementError(409, "VERSION_CONFLICT");
    }

    static ManagementError denied() {
        return new ManagementError(403, "FORBIDDEN");
    }

    static ManagementError missing() {
        return new ManagementError(404, "PROBLEM_NOT_FOUND");
    }

    static ManagementError unavailable() {
        return new ManagementError(503, "DEPENDENCY_UNAVAILABLE");
    }
}
