package com.codechallenge.auth.identity;

import com.codechallenge.auth.api.Page;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
class LoginMethodController {
    private final LoginMethods loginMethods;

    @GetMapping("/methods")
    Page<?> methods(
            @RequestHeader(value = "Authorization", required = false) String bearer,
            @RequestParam(defaultValue = "20") int limit,
            @RequestParam(required = false) String cursor) {
        return loginMethods.list(bearer, limit, cursor);
    }

    @DeleteMapping("/methods/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void unlink(@RequestHeader(value = "Authorization", required = false) String bearer, @PathVariable String id) {
        loginMethods.unlink(bearer, id);
    }
}
