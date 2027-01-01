package com.codechallenge.learning.classroom;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

final class Classroom {
    private Classroom() {}

    enum Role {
        STUDENT,
        TEACHING_ASSISTANT
    }

    enum MemberState {
        ACTIVE,
        REMOVED,
        LEFT
    }

    enum ClassState {
        ACTIVE,
        ARCHIVED
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record ClassView(UUID classId, String title, ClassState state, OffsetDateTime termEndsAt) {}

    record ClassRecord(ClassView view, UUID owner, long revision) {}

    record Member(
            UUID membershipId,
            UUID classId,
            UUID userId,
            Role role,
            MemberState state,
            long revision,
            List<UUID> groupIds) {}

    record Group(UUID groupId, String name) {}

    record Invite(UUID invitationId, OffsetDateTime expiresAt, String code) {
        @Override
        public String toString() {
            return "Invite[redacted]";
        }
    }

    record InviteRecord(UUID invitationId, UUID classId, OffsetDateTime expiresAt, OffsetDateTime revokedAt) {}

    record InviteView(UUID invitationId, OffsetDateTime expiresAt, OffsetDateTime revokedAt, String state) {}

    record Page<T>(List<T> items, String nextCursor) {}

    record CreateClass(String title, OffsetDateTime termEndsAt) {}

    record Reason(String reason) {}

    record CreateGroup(String name) {}

    record CreateInvite(OffsetDateTime expiresAt) {}

    record Join(String code) {
        @Override
        public String toString() {
            return "Join[redacted]";
        }
    }

    record Assign(UUID userId, List<UUID> groupIds, String reason) {}

    record Change(Role role, MemberState state, List<UUID> groupIds, String reason) {}
}
