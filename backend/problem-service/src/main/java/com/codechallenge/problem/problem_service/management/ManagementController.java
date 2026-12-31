package com.codechallenge.problem.problem_service.management;

import com.codechallenge.problem.problem_service.catalog.CatalogError;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class ManagementController {
    private final ManagementService service;

    ManagementController(ManagementService service) {
        this.service = service;
    }

    private static ObjectNode body(HttpServletRequest request) {
        int limit = request.getRequestURI().endsWith("/test-suites") ? 40 * 1048576 : 1048576;
        if (request.getContentLengthLong() > limit) throw new ManagementError(413, "REQUEST_TOO_LARGE");
        byte[] raw;
        try {
            raw = request.getInputStream().readNBytes(limit + 1);
        } catch (java.io.IOException e) {
            throw new ManagementError(400, "INVALID_REQUEST");
        }
        if (raw.length > limit) throw new ManagementError(413, "REQUEST_TOO_LARGE");
        try {
            return ManagementInput.parse(java.nio.charset.StandardCharsets.UTF_8
                    .newDecoder()
                    .decode(java.nio.ByteBuffer.wrap(raw))
                    .toString());
        } catch (java.nio.charset.CharacterCodingException failure) {
            throw new ManagementError(400, "INVALID_REQUEST");
        }
    }

    private static ResponseEntity<?> respond(ManagementService.Reply reply) {
        var response = ResponseEntity.status(reply.status()).cacheControl(CacheControl.noStore());
        if (reply.etag() != null) response.eTag(reply.etag());
        if (reply.status() == 201) {
            var value = reply.body();
            String path = value.has("cases")
                    ? "/api/v1/admin/test-suites/"
                            + value.get("testSuiteVersionId").asText()
                    : "/api/v1/admin/problems/" + value.get("problemId").asText() + "/versions/"
                            + value.get("problemVersionId").asText();
            response.location(java.net.URI.create(path));
        }
        return reply.status() == 204 ? response.build() : response.body(reply.body());
    }

    @GetMapping(value = "/api/v1/admin/problems")
    ResponseEntity<?> list(@RequestHeader HttpHeaders headers) {
        return respond(service.read(headers, "list", null, null, null));
    }

    @GetMapping(value = "/api/v1/admin/problems/{p}/versions")
    ResponseEntity<?> versions(@RequestHeader HttpHeaders headers, @PathVariable String p) {
        return respond(service.read(headers, "versions", p, null, null));
    }

    @GetMapping(value = "/api/v1/admin/problems/{p}/versions/{v}")
    ResponseEntity<?> version(@RequestHeader HttpHeaders headers, @PathVariable String p, @PathVariable String v) {
        return respond(service.read(headers, "version", p, v, null));
    }

    @GetMapping(value = "/api/v1/admin/problems/{p}/versions/{v}/content")
    ResponseEntity<?> content(@RequestHeader HttpHeaders headers, @PathVariable String p, @PathVariable String v) {
        return respond(service.read(headers, "content", p, v, null));
    }

    @GetMapping(value = "/api/v1/admin/problems/{p}/versions/{v}/test-suites")
    ResponseEntity<?> suites(@RequestHeader HttpHeaders headers, @PathVariable String p, @PathVariable String v) {
        return respond(service.read(headers, "suites", p, v, null));
    }

    @GetMapping(value = "/api/v1/admin/test-suites/{s}")
    ResponseEntity<?> suite(@RequestHeader HttpHeaders headers, @PathVariable String s) {
        return respond(service.read(headers, "suite", null, null, s));
    }

    @PostMapping(value = "/api/v1/admin/problems", consumes = "application/json")
    ResponseEntity<?> create(@RequestHeader HttpHeaders headers, HttpServletRequest raw) {
        return respond(service.write(headers, "create", null, null, null, body(raw)));
    }

    @PostMapping(value = "/api/v1/admin/problems/{p}/versions", consumes = "application/json")
    ResponseEntity<?> newVersion(@RequestHeader HttpHeaders headers, @PathVariable String p, HttpServletRequest raw) {
        return respond(service.write(headers, "newVersion", p, null, null, body(raw)));
    }

    @PatchMapping(value = "/api/v1/admin/problems/{p}/versions/{v}", consumes = "application/json")
    ResponseEntity<?> patch(
            @RequestHeader HttpHeaders headers,
            @PathVariable String p,
            @PathVariable String v,
            HttpServletRequest raw) {
        return respond(service.write(headers, "patch", p, v, null, body(raw)));
    }

    @DeleteMapping(value = "/api/v1/admin/problems/{p}/versions/{v}")
    ResponseEntity<?> delete(@RequestHeader HttpHeaders headers, @PathVariable String p, @PathVariable String v) {
        return respond(service.write(headers, "delete", p, v, null, ManagementInput.JSON.createObjectNode()));
    }

    @PostMapping(value = "/api/v1/admin/problems/{p}/versions/{v}/publications", consumes = "application/json")
    ResponseEntity<?> publish(
            @RequestHeader HttpHeaders headers,
            @PathVariable String p,
            @PathVariable String v,
            HttpServletRequest raw) {
        return respond(service.write(headers, "publish", p, v, null, body(raw)));
    }

    @PostMapping(value = "/api/v1/admin/problems/{p}/versions/{v}/restorations", consumes = "application/json")
    ResponseEntity<?> restore(
            @RequestHeader HttpHeaders headers,
            @PathVariable String p,
            @PathVariable String v,
            HttpServletRequest raw) {
        return respond(service.write(headers, "restore", p, v, null, body(raw)));
    }

    @PostMapping(value = "/api/v1/admin/problems/{p}/versions/{v}/visibility-changes", consumes = "application/json")
    ResponseEntity<?> visibility(
            @RequestHeader HttpHeaders headers,
            @PathVariable String p,
            @PathVariable String v,
            HttpServletRequest raw) {
        return respond(service.write(headers, "visibility", p, v, null, body(raw)));
    }

    @PostMapping(value = "/api/v1/admin/problems/{p}/versions/{v}/test-suites", consumes = "application/json")
    ResponseEntity<?> createSuite(
            @RequestHeader HttpHeaders headers,
            @PathVariable String p,
            @PathVariable String v,
            HttpServletRequest raw) {
        return respond(service.write(headers, "createSuite", p, v, null, body(raw)));
    }

    @PostMapping(
            value = "/api/v1/admin/problems/{p}/versions/{v}/test-suites/{s}/verifications",
            consumes = "application/json")
    ResponseEntity<?> verify(
            @RequestHeader HttpHeaders headers,
            @PathVariable String p,
            @PathVariable String v,
            @PathVariable String s,
            HttpServletRequest raw) {
        return respond(service.write(headers, "verify", p, v, s, body(raw)));
    }

    @PostMapping(
            value = "/api/v1/admin/problems/{p}/versions/{v}/test-suites/{s}/activations",
            consumes = "application/json")
    ResponseEntity<?> activate(
            @RequestHeader HttpHeaders headers,
            @PathVariable String p,
            @PathVariable String v,
            @PathVariable String s,
            HttpServletRequest raw) {
        return respond(service.write(headers, "activate", p, v, s, body(raw)));
    }

    @PostMapping("/internal/v1/problem/submission-configs/resolve")
    ResponseEntity<?> resolve(@RequestHeader HttpHeaders headers, HttpServletRequest request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.resolve(headers, body(request)));
    }

    @GetMapping("/internal/v1/problem/test-suites/{s}/attempts/{attempt}")
    ResponseEntity<?> runner(
            @RequestHeader HttpHeaders headers,
            @PathVariable String s,
            @PathVariable String attempt,
            @RequestParam long leaseGeneration) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(service.runner(headers, s, attempt, leaseGeneration));
    }

    @org.springframework.web.bind.annotation.ModelAttribute
    void validatePath(HttpServletRequest request) {
        var variables =
                request.getAttribute(org.springframework.web.servlet.HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
        if (variables instanceof Map<?, ?> ids) {
            for (Object id : ids.values())
                if (!id.toString().matches("[A-Za-z0-9][A-Za-z0-9_-]{0,95}"))
                    throw new ManagementError(400, "INVALID_ID");
        }
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<?> error(Exception e) {
        int status = 500;
        String code = "INTERNAL_ERROR";
        if (e instanceof ManagementError m) {
            status = m.status;
            code = m.getMessage();
        } else if (e instanceof CatalogError c) {
            status = c.status;
            code = c.getMessage();
        } else if (e instanceof org.springframework.dao.DataAccessException) {
            status = 503;
            code = "DEPENDENCY_UNAVAILABLE";
        } else if (e instanceof org.springframework.web.bind.ServletRequestBindingException
                || e instanceof org.springframework.beans.TypeMismatchException
                || e instanceof org.springframework.http.converter.HttpMessageNotReadableException) {
            status = 400;
            code = "INVALID_REQUEST";
        }
        String trace = org.slf4j.MDC.get("traceId");
        var response = ResponseEntity.status(status)
                .cacheControl(CacheControl.noStore())
                .contentType(MediaType.APPLICATION_PROBLEM_JSON);
        if (status == 401) response.header(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        return response.body(Map.of(
                "type",
                "about:blank",
                "status",
                status,
                "title",
                HttpStatus.valueOf(status).getReasonPhrase(),
                "code",
                code,
                "traceId",
                trace == null ? UUID.randomUUID().toString() : trace));
    }
}
