"""Run CC-139 acceptance checks over real HTTPS with disposable PostgreSQL databases."""

import argparse
from concurrent.futures import ThreadPoolExecutor
import contextlib
from datetime import datetime, timedelta, timezone
import hashlib
import json
import os
from pathlib import Path
import secrets
import socket
import ssl
import tempfile
from uuid import UUID

import verify_identity as platform
from platform_env import AUTH, GATEWAY, LEARNING, USER, generate

CLASSES = "/api/v1/classes"
MEMBERSHIPS = "/api/v1/class-memberships"
SERVICES = (AUTH, LEARNING, GATEWAY)


def bearer(session, **extra):
    return {"Authorization": "Bearer " + session["accessToken"], **extra}


def fixture(email_label, instructor):
    email = email_label + "@example.invalid"
    password = secrets.token_urlsafe(32)
    salt = secrets.token_bytes(16)
    encoded = (salt + hashlib.pbkdf2_hmac("sha256", password.encode(), salt, 600_000)).hex()
    user = UUID(platform.sql(AUTH, f"""
        INSERT INTO auth_v1.account(email_key, state, email_verified_at)
        VALUES ('{email}', 'ACTIVE', now()) RETURNING user_id
    """))
    platform.sql(AUTH, f"""
        INSERT INTO auth_v1.auth_credential(user_id, password_hash) VALUES ('{user}', '{encoded}');
        INSERT INTO auth_v1.auth_identity(user_id, provider, provider_subject) VALUES ('{user}', 'EMAIL', '{email}')
    """)
    if instructor:
        platform.sql(AUTH, f"""
            INSERT INTO auth_v1.account_role(user_id, system_role, granted_by)
            VALUES ('{user}', 'INSTRUCTOR', '{user}')
        """)
    return {"email": email, "password": password}


def run(auth_process):
    results = []

    def case(label, resource, expected, method="GET", body=None, headers=None, target=GATEWAY):
        data = platform.check(label, target, resource, expected, method, body, headers)
        results.append({"case": label, "status": expected})
        return data

    def login(label, instructor):
        return case("Đăng nhập " + label, "/api/v1/auth/sessions", 201, "POST", fixture(label, instructor))

    def create(url, body, session, label, expected=201, request_key=None, **headers):
        return case(label, url, expected, "POST", body,
                    bearer(session, **{"Idempotency-Key": request_key or secrets.token_urlsafe(24), **headers}))

    teacher_a, teacher_b = login("teacher-a", True), login("teacher-b", True)
    student, assistant = login("student", False), login("assistant", False)
    create(CLASSES, {"title": "Trái quyền"}, student, "AC1 · Sinh viên không tạo lớp", 403)
    a = CLASSES + "/" + create(CLASSES, {"title": "Lớp A"}, teacher_a, "AC1 · Tạo lớp A")["classId"]
    b = CLASSES + "/" + create(CLASSES, {"title": "Lớp B"}, teacher_b, "AC1 · Tạo lớp B")["classId"]
    expiry = (datetime.now(timezone.utc) + timedelta(days=1)).isoformat()

    def invite(clazz, teacher):
        return create(clazz + "/invitations", {"expiresAt": expiry}, teacher, "AC1 · Phát mã mời")

    code = invite(a, teacher_a)["code"]
    request_key = secrets.token_urlsafe(24)
    with ThreadPoolExecutor(max_workers=3) as pool:
        tasks = [pool.submit(create, MEMBERSHIPS, {"code": code}, assistant,
                             f"AC2 · Tham gia đồng thời lần {n}", 200, request_key if n < 3 else None)
                 for n in range(1, 4)]
        joined = [future.result()["membershipId"] for future in tasks]
    assert len(set(joined)) == 1
    assert platform.sql(LEARNING, f"SELECT count(*) FROM learning_v1.class_membership WHERE membership_id = '{UUID(joined[0])}'") == "1"

    revoked = invite(a, teacher_a)
    case("AC1 · Thu hồi mã", a + "/invitations/" + revoked["invitationId"], 204, "DELETE", headers=bearer(teacher_a))
    create(MEMBERSHIPS, {"code": revoked["code"]}, student, "AC2 · Mã đã thu hồi", 404)
    expired = invite(a, teacher_a)
    platform.sql(LEARNING, "UPDATE learning_v1.class_invitation SET expires_at = clock_timestamp() "
                 f"WHERE invitation_id = '{UUID(expired['invitationId'])}'")
    create(MEMBERSHIPS, {"code": expired["code"]}, student, "AC2 · Mã hết hạn", 404)
    assert platform.sql(LEARNING, f"SELECT count(*) FROM learning_v1.class_membership WHERE user_id = '{UUID(student['userId'])}'") == "0"

    group = create(b + "/groups", {"name": "Nhóm 1"}, teacher_b, "FR-13 · Tạo nhóm")
    assignment = create(b + "/teaching-assistant-assignments",
                        {"userId": assistant["userId"], "groupIds": [group["groupId"]], "reason": "Hỗ trợ nhóm"},
                        teacher_b, "FR-13 · Phân công trợ giảng")
    roster = b + "/memberships"
    case("FR-13 · Trợ giảng đọc nhóm được giao", roster, 200, headers=bearer(assistant))
    case("CC-63 AC4 · Sinh viên A không đọc danh sách lớp A", a + "/memberships", 403,
         headers=bearer(assistant))
    case("CC-63 AC4 · Giả role không cấp quyền lớp A", a + "/memberships", 403,
         headers=bearer(assistant, **{"X-Role": "INSTRUCTOR", "X-User-Id": teacher_a["userId"]}), target=LEARNING)
    case("CC-63 AC4 · Gọi Learning trực tiếp đúng phân công", roster, 200,
         headers=bearer(assistant), target=LEARNING)

    create(MEMBERSHIPS, {"code": invite(b, teacher_b)["code"]}, assistant, "FR-13 · Chặn trùng vai", 409)
    case("FR-13 · Thu hồi phân công", roster + "/" + assignment["membershipId"], 200, "PUT",
         {"role": "TEACHING_ASSISTANT", "state": "REMOVED", "groupIds": [], "reason": "Kết thúc phân công"},
         bearer(teacher_b, **{"If-Match": f'"{assignment["revision"]}"'}))
    case("FR-13 · Phiên cũ mất quyền lớp B", roster, 404, headers=bearer(assistant))
    case("FR-13 · Phiên cũ giữ quyền lớp A", a, 200, headers=bearer(assistant))
    case("NFR-01 · Dịch vụ đích xác minh lại phiên", b, 404, headers=bearer(assistant), target=LEARNING)
    case("NFR-01 · Auth nội bộ không qua Gateway",
         f"/internal/v1/accounts/{assistant['userId']}/classroom-eligibility", 404, headers=bearer(teacher_a))
    create(a + "/archivals", {"reason": "Kết thúc kỳ"}, teacher_a, "AC1 · Lưu trữ lớp",
           **{"If-Match": '"1"'})
    case("AC1 · Còn đọc lịch sử đúng quyền", a, 200, headers=bearer(assistant))
    create(a + "/invitations", {"expiresAt": expiry}, teacher_a, "AC1 · Không phát mã cho lớp lưu trữ", 409)
    case("NFR-01 · Thu hồi phiên", "/api/v1/auth/sessions/" + student["sessionId"], 204, "DELETE", headers=bearer(student))
    case("NFR-01 · Gateway từ chối phiên đã thu hồi", CLASSES, 401, headers=bearer(student))
    platform.stop(auth_process)
    case("NFR-01 · Gateway thất bại an toàn khi Auth dừng", CLASSES, 503, headers=bearer(teacher_a))
    case("NFR-01 · Learning thất bại an toàn khi Auth dừng", CLASSES, 503,
         headers=bearer(teacher_a), target=LEARNING)
    return results


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--report", type=Path)
    args = parser.parse_args()
    with contextlib.ExitStack() as cleanup:
        platform.cleanup = cleanup
        platform.folder = Path(cleanup.enter_context(tempfile.TemporaryDirectory())).resolve()
        platform.runtime = {
            key: value for key, value in os.environ.items()
            if key.upper() in {"PATH", "SYSTEMROOT", "TEMP", "TMP", "USERPROFILE", "LANG"}
        }
        with contextlib.ExitStack() as bindings:
            platform.ports = {}
            for name in (*SERVICES, USER):
                listener = bindings.enter_context(socket.socket())
                listener.bind(("127.0.0.1", 0))
                platform.ports[name] = listener.getsockname()[1]
        keys = platform.folder / "keys"
        platform.settings = generate(keys, platform.ports)
        for name in SERVICES:
            platform.settings[name].update(
                SPRING_PROFILES_ACTIVE="local",
                SPRING_APPLICATION_JSON=json.dumps({
                    f"spring.cloud.discovery.client.simple.instances.{peer}[0].uri":
                    f"https://127.0.0.1:{platform.ports[peer]}" for peer in (AUTH, LEARNING, USER)
                }),
            )
        platform.tls = ssl.create_default_context(cafile=str(keys / "ca.pem"))
        platform.databases = {}
        for name in (AUTH, LEARNING):
            secret = secrets.token_urlsafe(32)
            container, (port,) = platform.container(
                "postgres:16", [5432], "-e", "POSTGRES_PASSWORD=" + secret, "-e", "POSTGRES_DB=identity_test"
            )
            platform.databases[name] = container
            platform.settings[name].update(
                SPRING_DATASOURCE_URL=f"jdbc:postgresql://127.0.0.1:{port}/identity_test",
                DB_USERNAME="postgres", DB_PASSWORD=secret,
            )
        platform.settings[AUTH].update(SPRING_MAIL_HOST="127.0.0.1", AUTH_SMTP_STARTTLS="false", MANAGEMENT_HEALTH_MAIL_ENABLED="false")
        auth = platform.start(AUTH)
        platform.ready(AUTH)
        platform.start(LEARNING)
        platform.ready(LEARNING)
        platform.start(GATEWAY)
        platform.ready(GATEWAY)
        try:
            cases = run(auth)
        except Exception:
            for name in SERVICES:
                log = platform.folder / (name + ".log")
                print(name, "recent diagnostic lines", flush=True)
                for line in log.read_text(encoding="utf-8", errors="replace").splitlines()[-8:]:
                    print(line, flush=True)
            raise
    if args.report:
        with args.report.open("x", encoding="utf-8") as report:
            json.dump({"issue": "CC-139", "cases": cases}, report, ensure_ascii=False, indent=2)


if __name__ == "__main__":
    main()
