package com.codechallenge.problem.problem_service.catalog;

import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/problems")
class CatalogController {
    private final CatalogService service;

    CatalogController(CatalogService service) {
        this.service = service;
    }

    @GetMapping
    CatalogQuery.Page list(@RequestParam MultiValueMap<String, String> params, @RequestHeader HttpHeaders headers) {
        return service.list(CatalogQuery.parse(params), params.getFirst("cursor"), headers);
    }

    @GetMapping("/{problem}/versions/{version}")
    CatalogQuery.Detail detail(
            @PathVariable String problem, @PathVariable String version, @RequestHeader HttpHeaders headers) {
        return service.detail(CatalogQuery.id(problem), CatalogQuery.id(version), headers);
    }

    @ExceptionHandler(CatalogError.class)
    ResponseEntity<?> error(CatalogError error) {
        String trace = org.slf4j.MDC.get("traceId");
        var response = ResponseEntity.status(error.status).contentType(MediaType.APPLICATION_PROBLEM_JSON);
        if (error.status == 401) response.header(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        return response.body(Map.of(
                "type",
                "about:blank",
                "title",
                org.springframework.http.HttpStatus.valueOf(error.status).getReasonPhrase(),
                "status",
                error.status,
                "code",
                error.getMessage(),
                "traceId",
                trace == null ? UUID.randomUUID().toString() : trace));
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<?> unexpected() {
        return error(new CatalogError(500, "INTERNAL_ERROR"));
    }

    @ExceptionHandler(org.springframework.dao.DataAccessException.class)
    ResponseEntity<?> database() {
        return error(CatalogError.unavailable());
    }
}
