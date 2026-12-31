package com.codechallenge.problem.problem_service.catalog;

public final class CatalogError extends RuntimeException {
    public final int status;

    CatalogError(int status, String code) {
        super(code);
        this.status = status;
    }

    static CatalogError invalid() {
        return new CatalogError(400, "INVALID_REQUEST");
    }

    static CatalogError unauthorized() {
        return new CatalogError(401, "AUTHENTICATION_REQUIRED");
    }

    static CatalogError unavailable() {
        return new CatalogError(503, "DEPENDENCY_UNAVAILABLE");
    }

    static CatalogError missing() {
        return new CatalogError(404, "PROBLEM_NOT_FOUND");
    }
}
