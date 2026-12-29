"""CC-63 HTTPS checks for the disposable verify_identity stack."""
import secrets
from uuid import UUID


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
    stack.sql(auth, f"update auth_v1.account set state='LOCKED' where user_id='{other}'")
    probe("locked", gateway, admin, 401, editor)
    stack.sql(auth, f"update auth_v1.account_role set revoked_at=now() where user_id='{uid}' and system_role='ADMIN'")
    for target in (gateway, problem):
        probe("revoked role", target, admin, 401, first)
    probe("login without ADMIN", gateway, admin, 403, login(a))
    stack.stop(processes[auth])
    for target in (gateway, problem):
        probe("Auth unavailable", target, admin, 503, second)
    probe("no write on outage", gateway, admin, 503, first, "POST", draft,
          {"Idempotency-Key": secrets.token_hex(16)})
    assert stack.sql(problem, "select count(*) from problem_v1.problem") == "1"
    return results
