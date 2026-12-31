package com.codechallenge.problem.problem_service.management;

import java.util.List;

// Both the live system role and the per-problem grant must permit the operation.
enum EditorPermission {
    EDIT(false, false),
    TESTS(true, false),
    PUBLISH(false, true),
    ACTIVATE(true, true);

    final boolean tests;
    final boolean publish;

    EditorPermission(boolean tests, boolean publish) {
        this.tests = tests;
        this.publish = publish;
    }

    static EditorPermission forOperation(String operation) {
        return switch (operation) {
            case "create", "newVersion", "patch", "content", "list", "versions", "version" -> EDIT;
            case "suite", "suites", "createSuite", "verify", "delete" -> TESTS;
            case "publish", "visibility", "restore" -> PUBLISH;
            case "activate" -> ACTIVATE;
            default -> throw ManagementError.denied();
        };
    }

    boolean allows(List<String> roles) {
        return (!tests || roles.contains("CONTENT_TESTS")) && (!publish || roles.contains("CONTENT_PUBLISH"));
    }
}
