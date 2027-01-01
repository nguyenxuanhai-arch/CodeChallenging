"""CC-63 HTTPS checks for the disposable verify_identity stack."""
import hashlib
import json
import secrets
import subprocess
from uuid import UUID


def prepare_submission(stack):
    fixture = stack.ROOT / "backend/submission-service/src/test/resources/cc68/problem-fixture.sql"
    subprocess.run(["docker", "exec", "-i", stack.databases[stack.PROBLEM], "psql", "-U", "postgres",
                    "-d", "problem_test"], input=fixture.read_bytes(), check=True, stdout=subprocess.DEVNULL)
    comparator = stack.sql(stack.PROBLEM, """
        set search_path=problem_v1,public;
        update version_control set active_suite='s68' where problem_version_id='v68';
        update problem_version set published_at=now() where problem_version_id='v68';
        update problem set current_version_id='v68', state='PUBLISHED' where problem_id='p68';
        select comparator_version_id from version_control where problem_version_id='v68'""")
    env = stack.settings[stack.SUBMISSION]
    env.update(AMQP_USER="fixture", AMQP_PASSWORD=secrets.token_hex(24), MANAGEMENT_HEALTH_RABBIT_ENABLED="false",
               JUDGING_RELAY_ENABLED="false", SPRING_RABBITMQ_PORT="1")
    registry = json.loads(env["SPRING_APPLICATION_JSON"])
    # Same UUID conversion as SuiteStore.metadata. No worker consumes this fixture.
    grading = str(UUID(bytes=hashlib.md5(b"grading:s68", usedforsecurity=False).digest(), version=3))
    registry["judging.profiles"] = [dict(configId="cc63", language="C", testSuiteVersionId="s68",
        comparatorVersionId=comparator, gradingConfigId=grading, runtimeDigest="sha256:" + "a" * 64,
        engineRevision="fixture", toolchain="fixture", compileArgs=["cc"], runArgs=["./a.out"],
        verifiedAt="2026-01-01T00:00:00Z", cpuMs=1000, wallMs=5000, memoryBytes=268435456, active=True)]
    env["SPRING_APPLICATION_JSON"] = json.dumps(registry)


def exercise_authorization(stack, processes):
    auth, gateway, problem = stack.AUTH, stack.GATEWAY, stack.PROBLEM
    admin = "/api/v1/admin/problems"
    base = "/api/v1/auth/"
    results = []

    def probe(label, target, path, expected, session=None, method="GET", body=None, headers=None):
        fields = dict(headers or {})
        if session:
            fields["Authorization"] = "Bearer " + session["accessToken"]
        actual, data = stack.request(target, path, method, body, fields)
        print(target, label, expected, actual, flush=True)
        results.append(dict(label=label, service=target, method=method, expected=expected, actual=actual))
        assert actual == expected, label
        return data

    def register(name):
        credentials = dict(email=name + "@example.invalid", password=secrets.token_urlsafe(32))
        def messages():
            return {m["ID"] for m in stack.request("mail", "/api/v1/messages")[1]["messages"]}
        prior = messages()
        cookie = probe(name + " register", gateway, base + "registrations", 202, None, "POST", credentials)
        stack.wait(lambda: messages() - prior)
        message, = messages() - prior
        proof = stack.request("mail", "/api/v1/message/" + message)[1]["Text"].strip().split()[-1]
        probe(name + " confirm", gateway, base + "email-verifications", 204, None, "POST",
              {"proof": proof}, {"Cookie": cookie})
        return credentials

    def login(credentials):
        return probe("login", gateway, base + "sessions", 201, None, "POST", credentials)

    a = register("first")
    first = login(a)
    b = register("second")
    second = login(b)
    uid = UUID(first["userId"])
    other = UUID(second["userId"])
    spoof = {"X-User-Id": str(other), "X-Role": "ADMIN", "X-Roles": "ADMIN,CONTENT_EDITOR"}
    sub = stack.SUBMISSION
    history = "/api/v1/submissions"
    batches = "/api/v1/admin/rejudge-batches"
    source = "int main(void){return 0;}"
    payload = dict(problemVersionId="v68", language="C", sourceCode=source)
    submit_headers = {**spoof, "Idempotency-Key": secrets.token_hex(16)}
    probe("reject body identity", gateway, history, 400, first, "POST",
          dict(payload, userId=str(other), role="ADMIN"), submit_headers)
    receipt = probe("submit with spoofed headers", gateway, history, 201, first, "POST", payload, submit_headers)
    rid = UUID(receipt["receiptId"])
    assert stack.sql(sub, "select user_id from submission_receipt") == str(uid)
    detail = history + "/" + str(rid)
    # Synthetic version for access checks only. No worker or evaluator runs here.
    stack.sql(sub, f"""begin;
        update judging_run set state='FINISHED',technical_verdict='WA',raw_score=0,passed_count=0,
            total_count=1, finalized_at=now() where receipt_id='{rid}';
        insert into submission_result_version(receipt_id,result_version_no,judging_run_id,operation_id,applied_by,reason)
            select receipt_id,1,judging_run_id,gen_random_uuid(),'fixture','CC-63'
            from judging_run where receipt_id='{rid}';
        commit""")
    rejudge = dict(receiptIds=[str(rid)], evaluationConfigId="cc63", reason="fixture")
    for target in (gateway, sub):
        probe("anonymous history", target, history, 401)
        own = probe("own history", target, history, 200, first)
        assert [row["receiptId"] for row in own["items"]] == [str(rid)]
        forged = {"X-User-Id": str(uid), "X-Role": "ADMIN"}
        foreign = probe("foreign history", target, history + "?userId=" + str(uid), 200, second, headers=forged)
        assert foreign["items"] == []
        for suffix in ("", "/results/1"):
            data = probe("owner " + (suffix or "detail"), target, detail + suffix, 200, first)
            assert data["sourceCode"] == source and data["submission"]["resultVersion"] == 1
            denied = probe("foreign " + (suffix or "detail"), target, detail + suffix, 404, second, headers=forged)
            assert source not in str(denied) and "verdict" not in str(denied)
        probe("no rejudge for learner", target, batches, 403, second, "POST", rejudge, submit_headers)
    assert stack.sql(sub, "select count(*) from rejudge_batch") == "0"
    for target in (gateway, problem):
        probe("missing bearer", target, admin, 401, headers=spoof)
        probe("ordinary user", target, admin, 403, first, headers=spoof)
    for role in ("ADMIN", "CONTENT_EDITOR"):
        stack.sql(auth, f"insert into auth_v1.account_role(user_id,system_role,granted_by) values('{uid}','{role}','{uid}')")
        probe("old revision", gateway, admin, 401, first)
        first = login(a)
        probe(role, gateway, admin, 403 if role == "ADMIN" else 200, first)
    probe("direct editor", problem, admin, 200, first)
    probe("cross owner revoke", gateway, base + "sessions/" + second["sessionId"], 404,
          first, "DELETE", headers=spoof)
    probe("other session intact", gateway, base + "sessions", 200, second)
    for target in (gateway, stack.USER):
        data = probe("profile owner", target, "/api/v1/me/profile?userId=" + str(other), 200, first, headers=spoof)
        assert data["userId"] == str(uid)
    probe("opaque session cannot provision", stack.USER, "/internal/v1/profiles/" + str(other),
          401, first, "PUT")
    draft = dict(title="Sample", difficulty="EASY", statement="Add", inputSpec="Two",
                 outputSpec="Sum", constraints="Small", languages=["JAVA"], topics=[], tags=[],
                 memoryLimitBytes=268435456, timeLimitMs=1000, referenceSolutionRef="fake-reference")
    key = {"Idempotency-Key": secrets.token_hex(16)}
    created = probe("create draft", gateway, admin, 201, first, "POST", draft, key)
    pid, version = UUID(created["problemId"]), UUID(created["problemVersionId"])
    path = f"{admin}/{pid}/versions/{version}"
    probe("creator reads", gateway, path, 200, first)
    probe("missing test permission", gateway, path + "/test-suites", 403, first)
    stack.sql(auth, f"""insert into auth_v1.account_role(user_id,system_role,granted_by)
              values ('{other}','ADMIN','{uid}'), ('{other}','CONTENT_EDITOR','{uid}')""")
    editor = login(b)
    assert str(pid) not in str(probe("filtered list", gateway, admin, 200, editor))
    for target in (gateway, problem):
        probe("read outside grant", target, path, 403, editor)
        probe("write outside grant", target, path, 403, editor, "PATCH", dict(draft, title="Rejected"))
    assert stack.sql(problem, f"select title from problem_v1.problem_version where problem_id='{pid}'") == "Sample"
    for granted in (True, False):
        stack.sql(problem, f"""select problem_v1.set_problem_editor('{uid}', '{pid}', '{other}',
                  {granted}, false, false, 'fixture')""")
        probe("same session after grant change", gateway, path, 200 if granted else 403, editor)
        probe("unrelated grant intact", gateway, path, 200, first)
    assert int(stack.sql(problem, f"""select count(*) from problem_v1.management_audit
               where actor='{other}' and not allowed""")) >= 4
    expired = login(a)
    stack.sql(auth, f"""update auth_v1.auth_session set access_until=now()
              where session_id='{UUID(expired["sessionId"])}'""")
    probe("expired", gateway, admin, 401, expired)
    revoked = login(a)
    probe("revoke own session", gateway, base + "sessions/" + revoked["sessionId"], 204, first, "DELETE")
    probe("revoked session", gateway, admin, 401, revoked)
    for target in (gateway, sub):
        probe("revoked owner", target, detail, 401, revoked)
        probe("active owner", target, detail, 200, first)
    stack.sql(auth, f"update auth_v1.account set state='LOCKED' where user_id='{other}'")
    probe("locked", gateway, admin, 401, editor)
    stack.sql(auth, f"update auth_v1.account_role set revoked_at=now() where user_id='{uid}' and system_role='ADMIN'")
    for target in (gateway, problem):
        probe("revoked role", target, admin, 401, first)
    probe("login without ADMIN", gateway, admin, 403, login(a))
    stack.stop(processes[auth])
    for target in (gateway, problem):
        probe("Auth unavailable", target, admin, 503, second)
    for target in (gateway, sub):
        probe("submission Auth outage", target, history, 503, first, "POST", payload,
              {"Idempotency-Key": secrets.token_hex(16)})
    assert stack.sql(sub, "select count(*) from submission_receipt") == "1"
    probe("no write on outage", gateway, admin, 503, first, "POST", draft,
          {"Idempotency-Key": secrets.token_hex(16)})
    assert stack.sql(problem, "select count(*) from problem_v1.problem where problem_id <> 'p68'") == "1"
    return results
