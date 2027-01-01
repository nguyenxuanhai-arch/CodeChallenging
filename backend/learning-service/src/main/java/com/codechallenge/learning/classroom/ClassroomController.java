package com.codechallenge.learning.classroom;

import com.codechallenge.learning.classroom.Classroom.Assign;
import com.codechallenge.learning.classroom.Classroom.Change;
import com.codechallenge.learning.classroom.Classroom.ClassView;
import com.codechallenge.learning.classroom.Classroom.CreateClass;
import com.codechallenge.learning.classroom.Classroom.CreateGroup;
import com.codechallenge.learning.classroom.Classroom.CreateInvite;
import com.codechallenge.learning.classroom.Classroom.Group;
import com.codechallenge.learning.classroom.Classroom.Invite;
import com.codechallenge.learning.classroom.Classroom.InviteView;
import com.codechallenge.learning.classroom.Classroom.Join;
import com.codechallenge.learning.classroom.Classroom.Member;
import com.codechallenge.learning.classroom.Classroom.MemberState;
import com.codechallenge.learning.classroom.Classroom.Page;
import com.codechallenge.learning.classroom.Classroom.Reason;
import com.codechallenge.learning.classroom.Classroom.Role;
import java.util.List;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestController
@RequestMapping("/api/v1")
class ClassroomController {
    private static final String KEY = "Idempotency-Key";

    private final ClassroomIdentity identity;
    private final ClassroomService service;

    ClassroomController(ClassroomIdentity identity, ClassroomService service) {
        this.identity = identity;
        this.service = service;
    }

    @PostMapping("/classes")
    ResponseEntity<ClassView> create(@RequestHeader HttpHeaders headers, @RequestBody CreateClass input) {
        var result = service.create(identity.current(headers), headers.getFirst(KEY), input);
        return versioned(HttpStatus.CREATED, result.view(), result.revision());
    }

    @GetMapping("/classes")
    ResponseEntity<Page<ClassView>> classes(
            @RequestHeader HttpHeaders headers,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") int limit) {
        var actor = identity.current(headers);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .header("X-Classroom-Create", Boolean.toString(actor.instructor()))
                .body(service.classes(actor, cursor, limit));
    }

    @GetMapping("/classes/{clazz}")
    ResponseEntity<ClassView> read(@RequestHeader HttpHeaders headers, @PathVariable UUID clazz) {
        var actor = identity.current(headers);
        var result = service.read(actor, clazz);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .header(
                        "X-Classroom-Manage",
                        Boolean.toString(actor.instructor() && actor.sub().equals(result.owner())))
                .eTag("\"" + result.revision() + "\"")
                .body(result.view());
    }

    @PostMapping("/classes/{clazz}/archivals")
    ResponseEntity<ClassView> archive(
            @RequestHeader HttpHeaders headers, @PathVariable UUID clazz, @RequestBody Reason input) {
        var result = service.archive(
                identity.current(headers), clazz, headers.getFirst(KEY), headers.getFirst(HttpHeaders.IF_MATCH), input);
        return versioned(HttpStatus.CREATED, result.view(), result.revision());
    }

    @GetMapping("/classes/{clazz}/invitations")
    ResponseEntity<List<InviteView>> invites(@RequestHeader HttpHeaders headers, @PathVariable UUID clazz) {
        return privateResponse(HttpStatus.OK, service.invites(identity.current(headers), clazz));
    }

    @PostMapping("/classes/{clazz}/invitations")
    ResponseEntity<Invite> invite(
            @RequestHeader HttpHeaders headers, @PathVariable UUID clazz, @RequestBody CreateInvite input) {
        return privateResponse(
                HttpStatus.CREATED, service.issue(identity.current(headers), clazz, headers.getFirst(KEY), input));
    }

    @DeleteMapping("/classes/{clazz}/invitations/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void revoke(@RequestHeader HttpHeaders headers, @PathVariable UUID clazz, @PathVariable UUID id) {
        service.revoke(identity.current(headers), clazz, id);
    }

    @PostMapping("/class-memberships")
    ResponseEntity<Member> join(@RequestHeader HttpHeaders headers, @RequestBody Join input) {
        var result = service.join(identity.current(headers), headers.getFirst(KEY), input);
        return versioned(HttpStatus.OK, result, result.revision());
    }

    @DeleteMapping("/classes/{clazz}/me/membership")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void leave(@RequestHeader HttpHeaders headers, @PathVariable UUID clazz) {
        service.leave(identity.current(headers), clazz);
    }

    @GetMapping("/classes/{clazz}/memberships")
    ResponseEntity<Page<Member>> members(
            @RequestHeader HttpHeaders headers,
            @PathVariable UUID clazz,
            @RequestParam(required = false) UUID groupId,
            @RequestParam(required = false) Role role,
            @RequestParam(required = false) MemberState state,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") int limit) {
        return privateResponse(
                HttpStatus.OK, service.members(identity.current(headers), clazz, groupId, role, state, cursor, limit));
    }

    @GetMapping("/classes/{clazz}/memberships/{id}")
    ResponseEntity<Member> member(@RequestHeader HttpHeaders headers, @PathVariable UUID clazz, @PathVariable UUID id) {
        var result = service.member(identity.current(headers), clazz, id);
        return versioned(HttpStatus.OK, result, result.revision());
    }

    @PutMapping("/classes/{clazz}/memberships/{id}")
    ResponseEntity<Member> update(
            @RequestHeader HttpHeaders headers,
            @PathVariable UUID clazz,
            @PathVariable UUID id,
            @RequestBody Change input) {
        var actor = identity.current(headers);
        if (input.state() == MemberState.ACTIVE) {
            identity.requireActiveAccount(service.memberAccount(actor, clazz, id));
        }
        var result = service.update(actor, clazz, id, headers.getFirst(HttpHeaders.IF_MATCH), input);
        return versioned(HttpStatus.OK, result, result.revision());
    }

    @GetMapping("/classes/{clazz}/groups")
    ResponseEntity<List<Group>> groups(@RequestHeader HttpHeaders headers, @PathVariable UUID clazz) {
        return privateResponse(HttpStatus.OK, service.groups(identity.current(headers), clazz));
    }

    @PostMapping("/classes/{clazz}/groups")
    ResponseEntity<Group> group(
            @RequestHeader HttpHeaders headers, @PathVariable UUID clazz, @RequestBody CreateGroup input) {
        return privateResponse(
                HttpStatus.CREATED, service.group(identity.current(headers), clazz, headers.getFirst(KEY), input));
    }

    @PostMapping("/classes/{clazz}/teaching-assistant-assignments")
    ResponseEntity<Member> assign(
            @RequestHeader HttpHeaders headers, @PathVariable UUID clazz, @RequestBody Assign input) {
        var actor = identity.current(headers);
        service.checkOwner(actor, clazz);
        if (input.userId() == null) throw ClassroomError.invalid();
        identity.requireActiveAccount(input.userId());
        var result = service.assign(actor, clazz, headers.getFirst(KEY), input);
        return versioned(HttpStatus.CREATED, result, result.revision());
    }

    private static <T> ResponseEntity<T> versioned(HttpStatus status, T body, long version) {
        return ResponseEntity.status(status)
                .cacheControl(CacheControl.noStore())
                .eTag("\"" + version + "\"")
                .body(body);
    }

    private static <T> ResponseEntity<T> privateResponse(HttpStatus status, T body) {
        return ResponseEntity.status(status)
                .cacheControl(CacheControl.noStore())
                .body(body);
    }
}

@RestControllerAdvice
class ClassroomProblems {
    @ExceptionHandler(ClassroomError.class)
    ProblemDetail problem(ClassroomError error) {
        var result = ProblemDetail.forStatus(error.status);
        result.setProperty("code", error.code);
        return result;
    }
}
