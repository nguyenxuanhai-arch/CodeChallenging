package com.codechallenge.learning.classroom;

import com.codechallenge.learning.classroom.Classroom.Change;
import com.codechallenge.learning.classroom.Classroom.ClassRecord;
import com.codechallenge.learning.classroom.Classroom.ClassState;
import com.codechallenge.learning.classroom.Classroom.ClassView;
import com.codechallenge.learning.classroom.Classroom.CreateClass;
import com.codechallenge.learning.classroom.Classroom.Group;
import com.codechallenge.learning.classroom.Classroom.InviteRecord;
import com.codechallenge.learning.classroom.Classroom.Member;
import com.codechallenge.learning.classroom.Classroom.MemberState;
import com.codechallenge.learning.classroom.Classroom.Role;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class ClassroomStore {
    private static final String MEMBER_COLUMNS =
            """
            SELECT m.membership_id, m.class_id, m.user_id, r.role, r.state, r.revision_no,
                   ARRAY(SELECT a.group_id FROM group_assignment a WHERE a.membership_id = m.membership_id
                           AND a.revoked_at IS NULL ORDER BY a.group_id) AS groups
            FROM class_membership m
            JOIN class_membership_revision r ON r.membership_id = m.membership_id AND r.superseded_at IS NULL
            """;

    private final JdbcClient db;

    ClassroomStore(JdbcClient db) {
        this.db = db;
    }

    ClassRecord createClass(UUID owner, CreateClass input) {
        return db.sql(
                        """
                INSERT INTO learning_class(title, term_ends_at, created_by) VALUES (?, ?, ?) RETURNING *
                """)
                .params(input.title(), input.termEndsAt(), owner)
                .query(ClassroomStore::classRow)
                .single();
    }

    ClassRecord classById(UUID id, boolean lock) {
        return db.sql("SELECT * FROM learning_class WHERE class_id = ?" + (lock ? " FOR UPDATE" : ""))
                .param(id)
                .query(ClassroomStore::classRow)
                .optional()
                .orElseThrow(ClassroomError::missing);
    }

    ClassRecord archive(UUID id, String reason) {
        return db.sql(
                        """
                UPDATE learning_class SET state = 'ARCHIVED', revision_no = revision_no + 1,
                    archived_at = now(), archive_reason = ? WHERE class_id = ? RETURNING *
                """)
                .params(reason, id)
                .query(ClassroomStore::classRow)
                .single();
    }

    List<ClassView> classes(UUID viewer, boolean instructor, UUID after, int limit) {
        return db.sql(
                        """
                SELECT c.* FROM learning_class c
                WHERE c.class_id > coalesce(?::uuid, '00000000-0000-0000-0000-000000000000'::uuid)
                  AND ((? AND c.created_by = ?) OR EXISTS (
                      SELECT 1 FROM class_membership m
                      JOIN class_membership_revision r ON r.membership_id = m.membership_id
                      WHERE m.class_id = c.class_id AND m.user_id = ? AND r.superseded_at IS NULL
                        AND r.state = 'ACTIVE' AND (r.role = 'STUDENT' OR EXISTS (
                            SELECT 1 FROM group_assignment a WHERE a.membership_id = m.membership_id
                              AND a.revoked_at IS NULL AND a.duty = 'TEACHING_ASSISTANT'))))
                ORDER BY c.class_id LIMIT ?
                """)
                .params(after, instructor, viewer, viewer, limit)
                .query((row, n) -> classRow(row, n).view())
                .list();
    }

    InviteRecord createInvite(UUID clazz, UUID actor, OffsetDateTime expires, String verifier) {
        return db.sql(
                        """
                INSERT INTO class_invitation(class_id, created_by, expires_at, code_verifier)
                VALUES (?, ?, ?, ?) RETURNING *
                """)
                .params(clazz, actor, expires, verifier)
                .query(ClassroomStore::inviteRow)
                .single();
    }

    Optional<InviteRecord> invitationByCode(String verifier) {
        return db.sql("SELECT * FROM class_invitation WHERE code_verifier = ?")
                .param(verifier)
                .query(ClassroomStore::inviteRow)
                .optional();
    }

    List<InviteRecord> invites(UUID clazz) {
        return db.sql("SELECT * FROM class_invitation WHERE class_id = ? ORDER BY created_at DESC, invitation_id")
                .param(clazz)
                .query(ClassroomStore::inviteRow)
                .list();
    }

    void revokeInvite(UUID clazz, UUID id) {
        int found = db.sql(
                        """
                UPDATE class_invitation SET revoked_at = coalesce(revoked_at, now())
                 WHERE class_id = ? AND invitation_id = ?
                """)
                .params(clazz, id)
                .update();
        if (found == 0) throw ClassroomError.missing();
    }

    void useInvite(UUID id) {
        int changed = db.sql(
                        """
                UPDATE class_invitation SET used_count = used_count + 1
                WHERE invitation_id = ? AND revoked_at IS NULL AND expires_at > clock_timestamp()
                """)
                .param(id)
                .update();
        if (changed != 1) throw ClassroomError.missing();
    }

    Optional<Member> memberByUser(UUID clazz, UUID user) {
        return db.sql(MEMBER_COLUMNS + " WHERE m.class_id = ? AND m.user_id = ?")
                .params(clazz, user)
                .query(ClassroomStore::memberRow)
                .optional();
    }

    Member memberById(UUID clazz, UUID membership) {
        return db.sql(MEMBER_COLUMNS + " WHERE m.class_id = ? AND m.membership_id = ?")
                .params(clazz, membership)
                .query(ClassroomStore::memberRow)
                .optional()
                .orElseThrow(ClassroomError::missing);
    }

    List<Member> members(UUID clazz, UUID assistant, UUID group, Role role, MemberState state, UUID after, int limit) {
        return db.sql(
                        MEMBER_COLUMNS
                                + """
                WHERE m.class_id = :classId
                  AND m.membership_id > coalesce(CAST(:after AS uuid), '00000000-0000-0000-0000-000000000000'::uuid)
                  AND (CAST(:role AS text) IS NULL OR r.role = :role)
                  AND (CAST(:state AS text) IS NULL OR r.state = :state)
                  AND ((CAST(:assistant AS uuid) IS NULL AND CAST(:groupId AS uuid) IS NULL) OR EXISTS (
                      SELECT 1 FROM group_assignment a WHERE a.membership_id = m.membership_id
                        AND a.revoked_at IS NULL
                        AND (CAST(:groupId AS uuid) IS NULL OR a.group_id = :groupId)
                        AND (CAST(:assistant AS uuid) IS NULL OR EXISTS (
                            SELECT 1 FROM group_assignment p
                            JOIN class_membership_revision pr ON pr.membership_id=p.membership_id
                            WHERE p.membership_id = :assistant AND p.group_id = a.group_id
                              AND p.revoked_at IS NULL AND p.duty = 'TEACHING_ASSISTANT'
                              AND pr.superseded_at IS NULL AND pr.state = 'ACTIVE'
                              AND pr.role = 'TEACHING_ASSISTANT'))))
                ORDER BY m.membership_id LIMIT :limit
                """)
                .param("classId", clazz)
                .param("after", after)
                .param("assistant", assistant)
                .param("groupId", group)
                .param("role", role == null ? null : role.name())
                .param("state", state == null ? null : state.name())
                .param("limit", limit)
                .query(ClassroomStore::memberRow)
                .list();
    }

    UUID createMember(UUID clazz, UUID user) {
        return db.sql("INSERT INTO class_membership(class_id, user_id) VALUES (?, ?) RETURNING membership_id")
                .params(clazz, user)
                .query(UUID.class)
                .single();
    }

    void changeMember(UUID id, long previous, UUID actor, Change change) {
        db.sql(
                        """
                UPDATE class_membership_revision SET superseded_at = now()
                 WHERE membership_id = ? AND superseded_at IS NULL
                """)
                .param(id)
                .update();
        db.sql(
                        """
                INSERT INTO class_membership_revision(membership_id, revision_no, role, state, changed_by, reason)
                VALUES (?, ?, ?, ?, ?, ?)
                """)
                .params(id, previous + 1, change.role().name(), change.state().name(), actor, change.reason())
                .update();
    }

    Group createGroup(UUID clazz, String name) {
        return db.sql(
                        """
                INSERT INTO class_group(class_id, name) VALUES (?, ?) ON CONFLICT DO NOTHING
                RETURNING group_id, name
                """)
                .params(clazz, name)
                .query(Group.class)
                .optional()
                .orElseThrow(() -> ClassroomError.conflict("GROUP_NAME_EXISTS"));
    }

    List<Group> groups(UUID clazz) {
        return db.sql("SELECT group_id, name FROM class_group WHERE class_id = ? ORDER BY name, group_id")
                .param(clazz)
                .query(Group.class)
                .list();
    }

    void replaceGroups(UUID clazz, UUID member, UUID actor, Change change) {
        var current = db.sql(
                        """
                SELECT group_id, duty FROM group_assignment
                 WHERE membership_id = ? AND revoked_at IS NULL
                """)
                .param(member)
                .query(Assignment.class)
                .list();
        for (var existing : current) {
            if (!change.groupIds().contains(existing.groupId())
                    || !change.role().name().equals(existing.duty())) {
                db.sql(
                                """
                        UPDATE group_assignment SET revoked_at = now(), revocation_reason = ?
                         WHERE membership_id = ? AND group_id = ? AND revoked_at IS NULL
                        """)
                        .params(change.reason(), member, existing.groupId())
                        .update();
            }
        }
        for (UUID group : change.groupIds()) {
            db.sql(
                            """
                    INSERT INTO group_assignment(class_id, group_id, membership_id, duty, granted_by, reason)
                    VALUES (?, ?, ?, ?, ?, ?) ON CONFLICT DO NOTHING
                    """)
                    .params(clazz, group, member, change.role().name(), actor, change.reason())
                    .update();
        }
    }

    private record Assignment(UUID groupId, String duty) {}

    private static ClassRecord classRow(ResultSet row, int index) throws SQLException {
        var view = new ClassView(
                row.getObject("class_id", UUID.class),
                row.getString("title"),
                ClassState.valueOf(row.getString("state")),
                row.getObject("term_ends_at", OffsetDateTime.class));
        return new ClassRecord(view, row.getObject("created_by", UUID.class), row.getLong("revision_no"));
    }

    private static InviteRecord inviteRow(ResultSet row, int index) throws SQLException {
        return new InviteRecord(
                row.getObject("invitation_id", UUID.class),
                row.getObject("class_id", UUID.class),
                row.getObject("expires_at", OffsetDateTime.class),
                row.getObject("revoked_at", OffsetDateTime.class));
    }

    private static Member memberRow(ResultSet row, int index) throws SQLException {
        var groups = row.getArray("groups");
        try {
            return new Member(
                    row.getObject("membership_id", UUID.class),
                    row.getObject("class_id", UUID.class),
                    row.getObject("user_id", UUID.class),
                    Role.valueOf(row.getString("role")),
                    MemberState.valueOf(row.getString("state")),
                    row.getLong("revision_no"),
                    Arrays.asList((UUID[]) groups.getArray()));
        } finally {
            groups.free();
        }
    }
}
