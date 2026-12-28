package com.codechallenge.user.user_service.profile;

import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@Profile("identity")
class ProfileController {
    private final JdbcTemplate db;
    private final ProfileIdentity identity;

    record OwnProfile(UUID userId, String displayName, String avatarRef, long version) {}

    ProfileController(JdbcTemplate db, ProfileIdentity identity) {
        this.db = db;
        this.identity = identity;
    }

    @org.springframework.web.bind.annotation.ExceptionHandler(ResponseStatusException.class)
    org.springframework.http.ResponseEntity<Void> denied(ResponseStatusException ex) {
        return org.springframework.http.ResponseEntity.status(ex.getStatusCode())
                .build();
    }

    @PutMapping("/internal/v1/profiles/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void provision(@PathVariable UUID id, @RequestHeader(value = "Authorization", required = false) String auth) {
        identity.requireProvisioner(auth);
        db.update(
                "insert into user_v1.profile(user_id,display_name) values(?,?) on conflict(user_id) do nothing",
                id,
                "Người học");
    }

    @GetMapping("/api/v1/me/profile")
    OwnProfile readOwn(@RequestHeader(value = "Authorization", required = false) String auth) {
        UUID owner = identity.currentUser(auth);
        return db
                .query(
                        "select user_id,display_name,avatar_ref,version_no from user_v1.profile where user_id=?",
                        (r, n) -> new OwnProfile(
                                r.getObject(1, UUID.class), r.getString(2), r.getString(3), r.getLong(4)),
                        owner)
                .stream()
                .findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE));
    }
}
