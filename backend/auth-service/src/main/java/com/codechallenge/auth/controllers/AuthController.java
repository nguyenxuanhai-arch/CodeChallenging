package com.codechallenge.auth.controllers;

import com.codechallenge.auth.entities.RefreshToken;
import com.codechallenge.auth.repositories.RefreshTokenRepository;
import com.codechallenge.auth.requests.LoginRequest;
import com.codechallenge.auth.requests.RequestTokenRequest;
import com.codechallenge.auth.resources.LoginResource;
import com.codechallenge.auth.resources.RefreshTokenResource;
import com.codechallenge.auth.services.interfaces.UserServiceInterface;
import com.codechallenge.auth.services.JwtService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import jakarta.validation.Valid;
import org.springframework.validation.annotation.Validated;
import com.codechallenge.auth.requests.BlacklistTokenRequest;
import com.codechallenge.auth.services.impl.BlacklistedService;
import java.util.Optional;
import java.util.logging.Logger;
import com.codechallenge.auth.resources.ApiResource;
import com.codechallenge.auth.resources.ApiResource.ErrorResource;
import com.codechallenge.auth.requests.RegisterRequest;
import com.codechallenge.auth.resources.RegisterResource;

@CrossOrigin(origins = "*")
@Validated
@RestController
@RequestMapping("/auth")
public class AuthController {

    private final UserServiceInterface userService;
    private final BlacklistedService blacklistedService;
    private final RefreshTokenRepository refreshTokenRepository;
    private final Logger logger = Logger.getLogger(AuthController.class.getName());
    private final JwtService jwtService;

    public AuthController(UserServiceInterface userService, BlacklistedService blacklistedService, RefreshTokenRepository refreshTokenRepository, JwtService jwtService) {
        this.userService = userService;
        this.blacklistedService = blacklistedService;
        this.refreshTokenRepository = refreshTokenRepository;
        this.jwtService = jwtService;
    }

    @PostMapping("register")
    public ResponseEntity<?> register(@Valid @RequestBody RegisterRequest request) {
        try {
            Object result = userService.create(request);
            if (result instanceof RegisterResource registerResource) {
                ApiResource<RegisterResource> response = ApiResource.ok(registerResource, "SUCCESS");
                return ResponseEntity.ok(response);
            }
            if (result instanceof ApiResource errorResource) {
                return ResponseEntity.unprocessableEntity().body(errorResource);
            }

            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(new ErrorResource("Network Error"));
        } catch (Exception e) {
            ApiResource<Void> errorResponse = ApiResource.<Void>builder()
                    .success(false)
                    .message("Network Error")
                    .status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .build();
            return ResponseEntity.internalServerError().body(errorResponse);
        }
    }

    @PostMapping("login")
    public ResponseEntity<?> login(@Valid @RequestBody LoginRequest request) {
        Object result = userService.authenticate(request);
        if (result instanceof LoginResource loginResource) {
            ApiResource<LoginResource> response = ApiResource.ok(loginResource, "SUCCESS");
            return ResponseEntity.ok(response);
        }

        if (result instanceof ApiResource errorResource) {
            return ResponseEntity.unprocessableEntity().body(errorResource);
        }

        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(new ErrorResource("Network Error"));
    }

    @PostMapping("blacklisted_tokens")
    public ResponseEntity<?> addTokenToBlacklist(@Valid @RequestBody BlacklistTokenRequest request) {
        try {
            Object result = blacklistedService.create(request);
            return ResponseEntity.ok(result);
        } catch (Exception e) {
            ApiResource<Void> errorResponse = ApiResource.<Void>builder()
                    .success(false)
                    .message("NetworkError")
                    .status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .build();
            return ResponseEntity.internalServerError().body(errorResponse);
        }
    }

    @GetMapping("logout")
    public ResponseEntity<?> logout(@RequestHeader("Authorization") String bearerToken) {
        try {
            String token = bearerToken.substring(7);
            BlacklistTokenRequest request = new BlacklistTokenRequest();
            request.setToken(token);
            blacklistedService.create(request);

            ApiResource<Void> response = ApiResource.<Void>builder()
                    .success(true)
                    .message("Đăng xuất thành công")
                    .status(HttpStatus.OK)
                    .build();

            return ResponseEntity.ok(response);

        } catch (Exception e) {

            ApiResource<Void> errorResponse = ApiResource.<Void>builder()
                    .success(false)
                    .message("Network Error")
                    .status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .build();
            return ResponseEntity.internalServerError().body(errorResponse);
        }
    }

    @PostMapping("refresh")
    public ResponseEntity<?> refresh(@Valid @RequestBody RequestTokenRequest request) {
        String refreshToken = request.getRefreshToken();
        if (!jwtService.isRefreshTokenValid(refreshToken)) {
            ApiResource<Void> errorResponse = ApiResource.<Void>builder()
                    .success(false)
                    .message("Refresh Token không hợp lệ")
                    .status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .build();
            return ResponseEntity.internalServerError().body(errorResponse);

        }

        Optional<RefreshToken> dbRefreshToken = refreshTokenRepository.findByRefreshToken(refreshToken);

        if (dbRefreshToken.isPresent()) {
            Long userId = dbRefreshToken.get().getUserId();
            String email = dbRefreshToken.get().getUser().getEmail();

            String newToken = jwtService.generateToken(userId, email, null);
            String newRefreshToken =jwtService.generateRefreshToken(userId, email);

            return ResponseEntity.ok(new RefreshTokenResource(newToken, newRefreshToken));
        }

        ApiResource<Void> errorResponse = ApiResource.<Void>builder()
                .success(false)
                .message("Network Error")
                .status(HttpStatus.INTERNAL_SERVER_ERROR)
                .build();
        return ResponseEntity.internalServerError().body(errorResponse);
    }
}

