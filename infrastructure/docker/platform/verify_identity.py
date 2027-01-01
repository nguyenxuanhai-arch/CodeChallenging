"""Real HTTPS integration check. Uses only disposable Docker databases and Mailpit."""
import argparse
import base64
import contextlib
import http.client
import json
import os
from pathlib import Path
import secrets
import socket
import ssl
import subprocess
import sys
import tempfile
import time

sys.path.insert(0, str(Path(__file__).resolve().parents[3] / "scripts"))
from platform_env import AUTH, USER, GATEWAY, PROBLEM, KEYTOOL, ROOT, SERVICES, generate


def docker(*args):
    return subprocess.check_output(["docker", *args], text=True).strip()


def container(image, ports, *args):
    bindings = [x for port in ports for x in ("-p", f"127.0.0.1::{port}")]
    cid = docker("run", "--rm", "-d", *bindings, *args, image)
    cleanup.callback(docker, "stop", "-t", "1", cid)
    return cid, [int(docker("port", cid, str(port) + "/tcp").split(":")[-1]) for port in ports]


SUBMISSION = "submission-service"


def database(service):
    return "problem_test" if service == PROBLEM else "identity_test"


def sql(service, query):
    return docker("exec", databases[service], "psql", "-U", "postgres", "-d", database(service),
                  "-v", "ON_ERROR_STOP=1", "-Atqc", query)


def wait(probe, seconds=50):
    for _ in range(seconds * 2):
        try:
            if probe():
                return
        except OSError:
            pass
        time.sleep(0.5)
    raise RuntimeError("Timeout waiting for " + probe.__name__)


def request(target, path, method="GET", body=None, headers=None):
    if target == "mail":
        connection = http.client.HTTPConnection("127.0.0.1", mail, timeout=5)
    else:
        connection = http.client.HTTPSConnection("127.0.0.1", ports[target], context=tls, timeout=10)
    with contextlib.closing(connection):
        if isinstance(body, dict):
            body = json.dumps(body)
            headers = {"Content-Type": "application/json", **(headers or {})}
        connection.request(method, path, body, headers or {})
        response = connection.getresponse()
        data = response.read()
        if target == GATEWAY and path == "/api/v1/me/profile" and response.status == 200:
            correlation.append(response.getheader("X-Request-ID"))
        if path == "/api/v1/auth/registrations" and response.status == 202:
            cookie = response.getheader("Set-Cookie")
            assert cookie.startswith("__Host-cc_registration=") and "Secure" in cookie and "HttpOnly" in cookie
            return response.status, cookie.split(";", 1)[0]
        return response.status, json.loads(data) if data else {}


def check(label, target, path, expected, *args, **kwargs):
    actual, data = request(target, path, *args, **kwargs)
    print(label, "expected", expected, "actual", actual, flush=True)
    if actual != expected:
        raise AssertionError(label)
    return data


def stop(process):
    if process.poll() is None:
        process.terminate()
        try:
            process.wait(timeout=8)
        except subprocess.TimeoutExpired:
            process.kill()
            process.wait()


def start(service):
    root = getattr(globals().get("args"), "cc63", None) if service in (GATEWAY, PROBLEM) else None
    root = root or ROOT
    jar, = (root / "backend" / service / "target").glob("*.jar")
    java = Path(KEYTOOL).resolve().with_name("java.exe" if os.name == "nt" else "java")
    log = cleanup.enter_context((folder / (service + ".log")).open("ab"))
    process = subprocess.Popen([str(java), "-XX:TieredStopAtLevel=1", "-jar", str(jar)],
                               env={**runtime, **settings[service]}, stdout=log, stderr=log,
                               creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0))
    cleanup.callback(stop, process)
    return process


def ready(service):
    def healthy():
        return request(service, "/actuator/health")[0] == 200
    wait(healthy)
    print(service, "HTTPS ready", flush=True)


def exercise():
    auth = start(AUTH)
    user_process = start(USER)
    start(GATEWAY)
    for name in SERVICES:
        ready(name)
    assert sql(USER, "select value from public.legacy_probe") == "preserve"
    print("Existing schema unchanged on migration", flush=True)
    base = "/api/v1/auth/"
    profile = "/api/v1/me/profile"
    inspect = "/internal/v1/introspect"
    form = {"Content-Type": "application/x-www-form-urlencoded"}
    check("No public introspection", GATEWAY, inspect, 404, "POST", "token=test", form)
    check("Missing workload", AUTH, inspect, 401, "POST", "token=test", form)
    check("No user-supplied identity", USER, profile, 401, headers={"X-User-Id": "1"})
    basic = base64.b64encode(("user-service:" + settings[USER]["IDENTITY_USER_SECRET"]).encode()).decode()
    client = {**form, "Authorization": "Basic " + basic}
    grant = "grant_type=client_credentials&scope="
    wrong = base64.b64encode(b"user-service:invalid").decode()
    check("Wrong client secret", AUTH, "/internal/v1/token", 401, "POST", grant + "session:inspect",
          {**form, "Authorization": "Basic " + wrong})
    check("No privilege escalation", AUTH, "/internal/v1/token", 403, "POST", grant + "profile:create", client)
    jwt = check("Authorized inspector", AUTH, "/internal/v1/token", 200, "POST",
                grant + "session:inspect", client)["access_token"]
    check("Wrong audience and scope", USER, "/internal/v1/profiles/00000000-0000-0000-0000-000000000001",
          403, "PUT", headers={"Authorization": "Bearer " + jwt})
    # Lose the local acknowledgement after the remote insert has committed.
    sql(AUTH, """CREATE FUNCTION interrupt_ack() RETURNS trigger LANGUAGE plpgsql AS $$
        BEGIN RAISE EXCEPTION 'simulated ack failure'; END $$;
        CREATE TRIGGER interrupt_ack BEFORE UPDATE ON auth_v1.profile_outbox
        FOR EACH ROW EXECUTE FUNCTION interrupt_ack()""")
    credentials = {"email": "learner@example.invalid", "password": secrets.token_urlsafe(32)}
    earlier = {**credentials, "password": secrets.token_urlsafe(32)}
    previous = check("Register first request", GATEWAY, base + "registrations", 202, "POST", earlier)
    wait(lambda: request("mail", "/api/v1/messages")[1]["messages"])
    initial = request("mail", "/api/v1/messages")[1]["messages"][0]["ID"]
    old_proof = request("mail", "/api/v1/message/" + initial)[1]["Text"].strip().split()[-1]
    browser = check("Register same email again", GATEWAY, base + "registrations", 202, "POST", credentials)
    assert browser != previous
    wait(lambda: len(request("mail", "/api/v1/messages")[1]["messages"]) == 2)
    message, = [m["ID"] for m in request("mail", "/api/v1/messages")[1]["messages"] if m["ID"] != initial]
    proof = request("mail", "/api/v1/message/" + message)[1]["Text"].strip().split()[-1]
    verify = base + "email-verifications"
    check("Missing registration cookie", GATEWAY, verify, 422, "POST", {"proof": old_proof})
    check("Earlier proof with new cookie", GATEWAY, verify, 422, "POST", {"proof": old_proof}, {"Cookie": browser})
    check("New proof with earlier cookie", GATEWAY, verify, 422, "POST", {"proof": proof}, {"Cookie": previous})
    assert sql(AUTH, "select count(*) from auth_v1.auth_credential") == "0"
    check("Activate second request", GATEWAY, verify, 204, "POST", {"proof": proof}, {"Cookie": browser})
    check("Reject replay", GATEWAY, verify, 422, "POST", {"proof": proof}, {"Cookie": browser})
    check("Reject losing request", GATEWAY, verify, 422, "POST", {"proof": old_proof}, {"Cookie": previous})
    check("Reject earlier password", GATEWAY, base + "sessions", 401, "POST", earlier)
    assert sql(AUTH, "select count(*) from auth_v1.pending_registration") == "0"
    first, second = [check("Login " + name, GATEWAY, base + "sessions", 201, "POST", credentials)
                     for name in ("A", "B")]
    owner = first["userId"]
    wait(lambda: sql(USER, "select user_id from user_v1.profile") == owner)
    wait(lambda: "Profile delivery pending" in (folder / (AUTH + ".log")).read_text(errors="replace"))
    stop(auth)
    assert sql(AUTH, "select user_id from auth_v1.profile_outbox where delivered_at is null") == owner
    sql(USER, "update user_v1.profile set display_name='preserved', version_no=2")
    sql(AUTH, "drop trigger interrupt_ack on auth_v1.profile_outbox")
    print("Remote commit and lost acknowledgement confirmed. Restarting Auth.", flush=True)
    auth = start(AUTH)
    ready(AUTH)
    wait(lambda: sql(AUTH, "select user_id from auth_v1.profile_outbox where delivered_at is not null") == owner)
    assert sql(USER, "select user_id,display_name,version_no from user_v1.profile") == owner + "|preserved|2"
    print("Exactly one matching UUID, no overwrite after replay", flush=True)
    a, b = [{"Authorization": "Bearer " + session["accessToken"]} for session in (first, second)]
    check("Old workload after signing key rotation", AUTH, inspect, 401, "POST", "token=test",
          {**form, "Authorization": "Bearer " + jwt})
    for target in (USER, GATEWAY):
        result = check("Own profile " + target, target, profile, 200, headers={**b, "X-User-Id": "other", "X-Role": "ADMIN"})
        assert result == {"userId": owner, "displayName": "preserved", "avatarRef": None, "version": 2}
    check("Revoke B", GATEWAY, base + "sessions/" + second["sessionId"], 204, "DELETE", headers=b)
    for target in (GATEWAY, USER):
        check("B rejected immediately " + target, target, profile, 401, headers=b)
        check("A still active " + target, target, profile, 200, headers=a)
    sql(AUTH, """insert into auth_v1.account_role(user_id,system_role,granted_by)
                 select user_id,'TEST',user_id from auth_v1.account""")
    for target in (GATEWAY, USER):
        check("Role revision invalidates A " + target, target, profile, 401, headers=a)
    third = check("Login after role change", GATEWAY, base + "sessions", 201, "POST", credentials)
    a = {"Authorization": "Bearer " + third["accessToken"]}
    check("New session accepted", GATEWAY, profile, 200, headers=a)
    stop(user_process)
    docker("exec", databases[USER], "pg_dump", "-U", "postgres", "-Fc", "-f", "/tmp/profile.dump",
           "-n", "user_v1", "identity_test")
    docker("exec", databases[USER], "createdb", "-U", "postgres", "restored")
    docker("exec", databases[USER], "pg_restore", "-U", "postgres", "-d", "restored",
           "--exit-on-error", "/tmp/profile.dump")
    settings[USER]["SPRING_DATASOURCE_URL"] = settings[USER]["SPRING_DATASOURCE_URL"].replace(
        "/identity_test", "/restored")
    start(USER)
    ready(USER)
    restored = check("Read restored profile", GATEWAY, profile, 200, headers=a)
    assert restored == result
    print("User restart and schema restore preserved UUID and version", flush=True)
    assert correlation and all(correlation)
    evidence = []
    for request_id in correlation:
        trace_ids = set()
        completed = []
        for service in SERVICES:
            records = [json.loads(line) for line in (folder / (service + ".log")).read_text(
                encoding="utf-8", errors="replace").splitlines() if line.startswith("{") and request_id in line]
            matched = [r for r in records if r.get("requestId") == request_id and r.get("operation")]
            assert matched, ("missing request context", service)
            trace_ids.update(r.get("traceId") for r in matched)
            completed.extend((r['@timestamp'], service, r['duration']) for r in matched)
        assert len(trace_ids) == 1 and None not in trace_ids, "broken distributed trace"
        evidence.append(dict(requestId=request_id, traceId=trace_ids.pop(),
                             completed=[dict(service=name, durationMs=duration)
                                        for _, name, duration in sorted(completed)]))
    assert len(set(correlation)) == len(correlation)
    print("Correlated Gateway, Auth and User:", len(correlation), flush=True)
    stop(auth)
    for target in (GATEWAY, USER):
        check("Auth down, fail closed " + target, target, profile, 503, headers=a)
    for log in folder.glob("*.log"):
        contents = log.read_text(errors="replace")
        for marker in (jwt, proof, old_proof, browser, previous, earlier["password"], first["accessToken"], credentials["password"],
                       settings[USER]["IDENTITY_USER_SECRET"], settings[GATEWAY]["IDENTITY_GATEWAY_SECRET"]):
            assert marker not in contents
    print("Selected secret markers absent from service logs", flush=True)
    return dict(cases=len(correlation), events=evidence, missing=0, forbiddenMatches=0)


if __name__ == "__main__":
    if not __debug__:
        raise RuntimeError("Run without -O")
    parser = argparse.ArgumentParser()
    parser.add_argument('--report', type=Path)
    parser.add_argument('--cc63', type=Path, help="Build root for Problem and Gateway (use . on integrated develop)")
    args = parser.parse_args()
    correlation = []
    runtime = {k: v for k, v in os.environ.items() if k.upper() in
               {"PATH", "SYSTEMROOT", "TEMP", "TMP", "HOME", "USERPROFILE", "LANG"}}
    with contextlib.ExitStack() as cleanup:
        folder = Path(cleanup.enter_context(tempfile.TemporaryDirectory())).resolve()
        ports = {}
        services = (*SERVICES, PROBLEM, SUBMISSION) if args.cc63 else SERVICES
        with contextlib.ExitStack() as bindings:
            for service in services:
                sock = bindings.enter_context(socket.socket())
                sock.bind(("127.0.0.1", 0))
                ports[service] = sock.getsockname()[1]
        settings = generate(folder / "keys", ports)
        if args.cc63:
            settings[AUTH]["IDENTITY_SUBMISSION_SECRET"] = settings[SUBMISSION]["IDENTITY_SUBMISSION_SECRET"] = secrets.token_hex(32)
        tls = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
        databases = {}
        for service in services:
            if args.cc63:
                registry = json.loads(settings[service]["SPRING_APPLICATION_JSON"])
                registry["spring.cloud.discovery.client.simple.instances.problem-service[0].uri"] = (
                    f"https://127.0.0.1:{ports[PROBLEM]}")
                registry["spring.cloud.discovery.client.simple.instances.submission-service[0].uri"] = (
                    f"https://127.0.0.1:{ports[SUBMISSION]}")
                settings[service]["SPRING_APPLICATION_JSON"] = json.dumps(registry)
            tls.load_verify_locations(cafile=str(folder / "keys" / "ca.pem"))
            if service == GATEWAY:
                continue
            os.environ["POSTGRES_PASSWORD"] = secrets.token_hex(32)
            databases[service], (pg,) = container("postgres:17", [5432], "-e", "POSTGRES_PASSWORD",
                                                  "-e", "POSTGRES_DB=" + database(service))
            settings[service].update(SPRING_DATASOURCE_URL=f"jdbc:postgresql://127.0.0.1:{pg}/{database(service)}",
                                     DB_USERNAME="postgres", DB_PASSWORD=os.environ.pop("POSTGRES_PASSWORD"))
        _, (smtp, mail) = container("axllent/mailpit:v1.35.1", [1025, 8025])
        settings[AUTH].update(SPRING_MAIL_HOST="127.0.0.1", SPRING_MAIL_PORT=str(smtp), AUTH_SMTP_STARTTLS="false")
        def postgres_ready():
            return subprocess.run(["docker", "exec", databases[USER], "pg_isready", "-h", "127.0.0.1",
                                   "-U", "postgres", "-d", "identity_test"], capture_output=True).returncode == 0
        wait(postgres_ready)
        sql(USER, "create table public.legacy_probe(value text); insert into public.legacy_probe values ('preserve')")
        if args.cc63:
            from verify_authorization import prepare_submission
            processes = {name: start(name) for name in services if name != SUBMISSION}
            ready(PROBLEM)
            prepare_submission(sys.modules[__name__])
            processes[SUBMISSION] = start(SUBMISSION)
            for name in services:
                ready(name)
            from verify_authorization import exercise_authorization
            report = exercise_authorization(sys.modules[__name__], processes)
        else:
            report = exercise()
    if args.report:
        with args.report.open('x', encoding='utf-8') as output:
            json.dump(report, output)
