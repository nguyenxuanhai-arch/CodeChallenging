package com.codechallenge.learning.classroom;

final class LabError extends RuntimeException {
    final int status;
    final String field;

    LabError(int status, String code, String field) {
        super(code);
        this.status = status;
        this.field = field;
    }

    static LabError fail(int status, String code) {
        return new LabError(status, code, "");
    }

    static void require(boolean condition, String field) {
        if (!condition) throw new LabError(422, "INVALID_LAB_CONFIGURATION", field);
    }
}
