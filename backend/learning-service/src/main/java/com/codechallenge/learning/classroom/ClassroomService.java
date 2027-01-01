package com.codechallenge.learning.classroom;

import com.codechallenge.learning.classroom.Classroom.Assign;
import com.codechallenge.learning.classroom.Classroom.Change;
import com.codechallenge.learning.classroom.Classroom.ClassRecord;
import com.codechallenge.learning.classroom.Classroom.ClassState;
import com.codechallenge.learning.classroom.Classroom.ClassView;
import com.codechallenge.learning.classroom.Classroom.CreateClass;
import com.codechallenge.learning.classroom.Classroom.CreateGroup;
import com.codechallenge.learning.classroom.Classroom.CreateInvite;
import com.codechallenge.learning.classroom.Classroom.Group;
import com.codechallenge.learning.classroom.Classroom.Invite;
import com.codechallenge.learning.classroom.Classroom.InviteRecord;
import com.codechallenge.learning.classroom.Classroom.InviteView;
import com.codechallenge.learning.classroom.Classroom.Join;
import com.codechallenge.learning.classroom.Classroom.Member;
import com.codechallenge.learning.classroom.Classroom.MemberState;
import com.codechallenge.learning.classroom.Classroom.Page;
import com.codechallenge.learning.classroom.Classroom.Reason;
import com.codechallenge.learning.classroom.Classroom.Role;
import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class ClassroomService {
    private final ClassroomStore store;
    private final ClassroomResponses responses;
    private final SecureRandom random = new SecureRandom();

    ClassroomService(ClassroomStore store, ClassroomResponses responses) {
        this.store = store;
        this.responses = responses;
    }

    @Transactional
    public ClassRecord create(ClassroomIdentity.Actor actor, String key, CreateClass input) {
        requireInstructor(actor);
        var normalized = new CreateClass(required(input.title(), 240), utc(input.termEndsAt()));
        return responses.once(
                actor.sub(),
                "create",
                key,
                normalized,
                ClassRecord.class,
                () -> store.createClass(actor.sub(), normalized));
    }

    @Transactional(readOnly = true)
    public Page<ClassView> classes(ClassroomIdentity.Actor actor, String cursor, int limit) {
        checkLimit(limit);
        String scope = "classes:" + actor.sub();
        var rows = store.classes(actor.sub(), actor.instructor(), responses.after(scope, cursor), limit + 1);
        return page(rows, limit, scope, ClassView::classId);
    }

    @Transactional(readOnly = true)
    public ClassRecord read(ClassroomIdentity.Actor actor, UUID id) {
        var classroom = store.classById(id, false);
        if (!owns(actor, classroom)) {
            var membership = activeMember(actor, id);
            if (membership.role() == Role.TEACHING_ASSISTANT
                    && membership.groupIds().isEmpty()) {
                throw ClassroomError.missing();
            }
        }
        return classroom;
    }

    @Transactional
    public ClassRecord archive(ClassroomIdentity.Actor actor, UUID clazz, String key, String etag, Reason input) {
        var classroom = owned(actor, clazz, true);
        String reason = required(input.reason(), 500);
        return responses.once(actor.sub(), "archive:" + clazz, key, new Reason(reason), ClassRecord.class, () -> {
            requireVersion(etag, classroom.revision());
            requireOpen(classroom);
            return store.archive(clazz, reason);
        });
    }

    @Transactional
    public Invite issue(ClassroomIdentity.Actor actor, UUID clazz, String key, CreateInvite input) {
        var classroom = owned(actor, clazz, true);
        var expires = utc(input.expiresAt());
        return responses.once(actor.sub(), "invite:" + clazz, key, new CreateInvite(expires), Invite.class, () -> {
            requireOpen(classroom);
            if (expires == null || !expires.isAfter(OffsetDateTime.now())) throw ClassroomError.invalid();
            byte[] bytes = new byte[18];
            random.nextBytes(bytes);
            String code = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
            var saved = store.createInvite(clazz, actor.sub(), expires, ClassroomResponses.digest(code));
            return new Invite(saved.invitationId(), saved.expiresAt(), code);
        });
    }

    @Transactional(readOnly = true)
    public List<InviteView> invites(ClassroomIdentity.Actor actor, UUID clazz) {
        var classroom = owned(actor, clazz, false);
        var now = OffsetDateTime.now();
        return store.invites(clazz).stream()
                .map(invite -> new InviteView(
                        invite.invitationId(),
                        invite.expiresAt(),
                        invite.revokedAt(),
                        inviteState(classroom, invite, now)))
                .toList();
    }

    @Transactional
    public void revoke(ClassroomIdentity.Actor actor, UUID clazz, UUID id) {
        owned(actor, clazz, true);
        store.revokeInvite(clazz, id);
    }

    @Transactional
    public Member join(ClassroomIdentity.Actor actor, String key, Join input) {
        String code = input.code();
        if (code == null || !code.matches("[A-Za-z0-9_-]{24}")) throw ClassroomError.missing();
        String verifier = ClassroomResponses.digest(code);
        var invite = store.invitationByCode(verifier).orElseThrow(ClassroomError::missing);
        var classroom = store.classById(invite.classId(), true);
        UUID clazz = classroom.view().classId();
        if (owns(actor, classroom)) throw ClassroomError.conflict("CLASS_ROLE_CONFLICT");
        var previous = store.memberByUser(clazz, actor.sub()).orElse(null);
        if (previous != null && previous.state() == MemberState.REMOVED) throw ClassroomError.missing();
        if (previous != null && previous.state() == MemberState.ACTIVE && previous.role() != Role.STUDENT) {
            throw ClassroomError.conflict("CLASS_ROLE_CONFLICT");
        }
        var result = responses.once(actor.sub(), "join", key, verifier, Member.class, () -> {
            if (previous != null && previous.state() == MemberState.ACTIVE) return previous;
            if (classroom.view().state() != ClassState.ACTIVE) throw ClassroomError.missing();
            store.useInvite(invite.invitationId());
            var id = previous == null ? store.createMember(clazz, actor.sub()) : previous.membershipId();
            var change = new Change(Role.STUDENT, MemberState.ACTIVE, List.of(), "Tham gia bằng mã mời");
            save(clazz, id, previous == null ? 0 : previous.revision(), actor.sub(), change);
            return store.memberById(clazz, id);
        });
        var current = store.memberById(clazz, result.membershipId());
        if (current.state() != MemberState.ACTIVE || current.role() != Role.STUDENT) {
            throw ClassroomError.conflict("MEMBERSHIP_CHANGED");
        }
        return current;
    }

    @Transactional
    public void leave(ClassroomIdentity.Actor actor, UUID clazz) {
        store.classById(clazz, true);
        var member = store.memberByUser(clazz, actor.sub()).orElseThrow(ClassroomError::missing);
        if (member.state() == MemberState.LEFT) return;
        if (member.state() != MemberState.ACTIVE) throw ClassroomError.missing();
        save(
                clazz,
                member.membershipId(),
                member.revision(),
                actor.sub(),
                new Change(member.role(), MemberState.LEFT, List.of(), "Tự rời lớp"));
    }

    @Transactional(readOnly = true)
    public Page<Member> members(
            ClassroomIdentity.Actor actor,
            UUID clazz,
            UUID group,
            Role role,
            MemberState state,
            String cursor,
            int limit) {
        checkLimit(limit);
        var classroom = store.classById(clazz, false);
        var assistant = rosterAssistant(actor, classroom);
        if (assistant != null && group != null && !assistant.groupIds().contains(group)) throw ClassroomError.missing();
        String scope = String.join(
                ":",
                "members",
                actor.sub().toString(),
                clazz.toString(),
                String.valueOf(group),
                String.valueOf(role),
                String.valueOf(state));
        var rows = store
                .members(
                        clazz,
                        assistant == null ? null : assistant.membershipId(),
                        group,
                        role,
                        state,
                        responses.after(scope, cursor),
                        limit + 1)
                .stream()
                .map(row -> assistant == null ? row : restrictGroups(row, assistant))
                .toList();
        return page(rows, limit, scope, Member::membershipId);
    }

    @Transactional(readOnly = true)
    public Member member(ClassroomIdentity.Actor actor, UUID clazz, UUID id) {
        var classroom = store.classById(clazz, false);
        var assistant = rosterAssistant(actor, classroom);
        var member = store.memberById(clazz, id);
        if (assistant == null) return member;
        var visible = restrictGroups(member, assistant);
        if (visible.groupIds().isEmpty()) throw ClassroomError.missing();
        return visible;
    }

    @Transactional
    public Group group(ClassroomIdentity.Actor actor, UUID clazz, String key, CreateGroup input) {
        var classroom = owned(actor, clazz, true);
        var normalized = new CreateGroup(required(input.name(), 120));
        return responses.once(actor.sub(), "group:" + clazz, key, normalized, Group.class, () -> {
            requireOpen(classroom);
            return store.createGroup(clazz, normalized.name());
        });
    }

    @Transactional(readOnly = true)
    public List<Group> groups(ClassroomIdentity.Actor actor, UUID clazz) {
        var assistant = rosterAssistant(actor, store.classById(clazz, false));
        var groups = store.groups(clazz);
        return assistant == null
                ? groups
                : groups.stream()
                        .filter(group -> assistant.groupIds().contains(group.groupId()))
                        .toList();
    }

    public void checkOwner(ClassroomIdentity.Actor actor, UUID clazz) {
        owned(actor, clazz, false);
    }

    public UUID memberAccount(ClassroomIdentity.Actor actor, UUID clazz, UUID id) {
        owned(actor, clazz, false);
        return store.memberById(clazz, id).userId();
    }

    @Transactional
    public Member assign(ClassroomIdentity.Actor actor, UUID clazz, String key, Assign input) {
        var classroom = owned(actor, clazz, true);
        if (input.userId() == null) throw ClassroomError.invalid();
        var change = normalized(
                clazz, new Change(Role.TEACHING_ASSISTANT, MemberState.ACTIVE, input.groupIds(), input.reason()));
        return responses.once(
                actor.sub(),
                "assign:" + clazz,
                key,
                new Assign(input.userId(), change.groupIds(), change.reason()),
                Member.class,
                () -> {
                    requireOpen(classroom);
                    if (classroom.owner().equals(input.userId())
                            || store.memberByUser(clazz, input.userId()).isPresent()) {
                        throw ClassroomError.conflict("MEMBERSHIP_EXISTS");
                    }
                    var id = store.createMember(clazz, input.userId());
                    save(clazz, id, 0, actor.sub(), change);
                    return store.memberById(clazz, id);
                });
    }

    @Transactional
    public Member update(ClassroomIdentity.Actor actor, UUID clazz, UUID id, String etag, Change input) {
        var classroom = owned(actor, clazz, true);
        var existing = store.memberById(clazz, id);
        requireVersion(etag, existing.revision());
        var change = normalized(clazz, input);
        if (existing.state() == MemberState.ACTIVE && existing.role() != change.role()) {
            throw ClassroomError.conflict("CLASS_ROLE_CONFLICT");
        }
        if (classroom.view().state() == ClassState.ARCHIVED
                && (existing.role() != change.role()
                        || change.state() == MemberState.ACTIVE
                                && (existing.state() != MemberState.ACTIVE
                                        || !existing.groupIds().containsAll(change.groupIds())))) {
            throw ClassroomError.conflict("CLASS_ARCHIVED");
        }
        save(clazz, id, existing.revision(), actor.sub(), change);
        return store.memberById(clazz, id);
    }

    private void save(UUID clazz, UUID id, long previous, UUID actor, Change change) {
        store.changeMember(id, previous, actor, change);
        store.replaceGroups(clazz, id, actor, change);
    }

    private Change normalized(UUID clazz, Change change) {
        var groups = change.groupIds();
        if (change.role() == null
                || change.state() == null
                || change.state() == MemberState.LEFT
                || groups == null
                || groups.size() > 100
                || groups.stream().anyMatch(Objects::isNull)
                || groups.stream().distinct().count() != groups.size()
                || change.state() != MemberState.ACTIVE && !groups.isEmpty()) {
            throw ClassroomError.invalid();
        }
        if (change.state() == MemberState.ACTIVE && change.role() == Role.TEACHING_ASSISTANT && groups.isEmpty()) {
            throw ClassroomError.invalid();
        }
        if (!groups.isEmpty()
                && !store.groups(clazz).stream().map(Group::groupId).toList().containsAll(groups)) {
            throw ClassroomError.invalid();
        }
        return new Change(
                change.role(), change.state(), groups.stream().sorted().toList(), required(change.reason(), 500));
    }

    private static Member restrictGroups(Member row, Member assistant) {
        return new Member(
                row.membershipId(),
                row.classId(),
                row.userId(),
                row.role(),
                row.state(),
                row.revision(),
                row.groupIds().stream().filter(assistant.groupIds()::contains).toList());
    }

    private Member rosterAssistant(ClassroomIdentity.Actor actor, ClassRecord classroom) {
        if (owns(actor, classroom)) return null;
        var membership = activeMember(actor, classroom.view().classId());
        if (membership.role() != Role.TEACHING_ASSISTANT) throw ClassroomError.forbidden();
        if (membership.groupIds().isEmpty()) throw ClassroomError.missing();
        return membership;
    }

    private Member activeMember(ClassroomIdentity.Actor actor, UUID clazz) {
        return store.memberByUser(clazz, actor.sub())
                .filter(member -> member.state() == MemberState.ACTIVE)
                .orElseThrow(ClassroomError::missing);
    }

    private ClassRecord owned(ClassroomIdentity.Actor actor, UUID clazz, boolean lock) {
        var classroom = store.classById(clazz, lock);
        if (owns(actor, classroom)) return classroom;
        if (classroom.owner().equals(actor.sub())
                || store.memberByUser(clazz, actor.sub())
                        .filter(member -> member.state() == MemberState.ACTIVE)
                        .isPresent()) {
            throw ClassroomError.forbidden();
        }
        throw ClassroomError.missing();
    }

    private static boolean owns(ClassroomIdentity.Actor actor, ClassRecord classroom) {
        return actor.instructor() && classroom.owner().equals(actor.sub());
    }

    private static void requireInstructor(ClassroomIdentity.Actor actor) {
        if (!actor.instructor()) throw ClassroomError.forbidden();
    }

    private static void requireOpen(ClassRecord classroom) {
        if (classroom.view().state() != ClassState.ACTIVE) throw ClassroomError.conflict("CLASS_ARCHIVED");
    }

    private static String inviteState(ClassRecord classroom, InviteRecord invite, OffsetDateTime now) {
        if (invite.revokedAt() != null) return "REVOKED";
        if (!invite.expiresAt().isAfter(now)) return "EXPIRED";
        return classroom.view().state() == ClassState.ARCHIVED ? "CLASS_ARCHIVED" : "ACTIVE";
    }

    private static String required(String text, int max) {
        if (text == null || text.isBlank() || text.strip().length() > max) throw ClassroomError.invalid();
        return text.strip();
    }

    private static OffsetDateTime utc(OffsetDateTime time) {
        return time == null ? null : time.withOffsetSameInstant(ZoneOffset.UTC);
    }

    private static void checkLimit(int limit) {
        if (limit < 1 || limit > 100) throw new ClassroomError(HttpStatus.BAD_REQUEST, "INVALID_PAGE_SIZE");
    }

    private static void requireVersion(String etag, long revision) {
        if (etag == null) throw new ClassroomError(HttpStatus.PRECONDITION_REQUIRED, "IF_MATCH_REQUIRED");
        if (!etag.equals("\"" + revision + "\"")) {
            throw new ClassroomError(HttpStatus.PRECONDITION_FAILED, "STALE_VERSION");
        }
    }

    private <T> Page<T> page(List<T> rows, int limit, String scope, Function<T, UUID> id) {
        if (rows.size() <= limit) return new Page<>(rows, null);
        return new Page<>(rows.subList(0, limit), responses.cursor(scope, id.apply(rows.get(limit - 1))));
    }
}
