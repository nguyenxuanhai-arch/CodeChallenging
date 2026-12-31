package com.codechallenge.submission.submission_service.submission;

import java.util.Map;
import java.util.UUID;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;

@org.springframework.web.bind.annotation.RestControllerAdvice(
        assignableTypes = {SubmissionController.class, GradeSourceController.class, AttemptController.class})
class SubmissionProblems {
    @ExceptionHandler(Submission.Failure.class)
    ResponseEntity<?> problem(Submission.Failure failure) {
        String trace = org.slf4j.MDC.get("traceId");
        if (trace == null) trace = org.slf4j.MDC.get("requestId");
        if (trace == null) trace = UUID.randomUUID().toString();
        var response = ResponseEntity.status(failure.status);
        if (failure.status == 401) response.header(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        return response.contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(Map.of(
                        "status",
                        failure.status,
                        "code",
                        failure.getMessage(),
                        "type",
                        "about:blank",
                        "traceId",
                        trace,
                        "title",
                        org.springframework.http.HttpStatus.valueOf(failure.status)
                                .getReasonPhrase()));
    }

    @ExceptionHandler(DataAccessException.class)
    ResponseEntity<?> unavailable() {
        return problem(Submission.unavailable());
    }

    @ExceptionHandler({
        org.springframework.web.bind.ServletRequestBindingException.class,
        org.springframework.http.converter.HttpMessageNotReadableException.class,
        org.springframework.web.bind.MethodArgumentNotValidException.class,
        org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class
    })
    ResponseEntity<?> invalid() {
        return problem(new Submission.Failure(400, "INVALID_REQUEST"));
    }
}
