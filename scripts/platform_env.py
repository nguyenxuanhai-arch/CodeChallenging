"""Local CA and per-service TLS settings for IntelliJ and isolated integration tests."""
import json
import os
from pathlib import Path
import secrets
import shutil
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
AUTH, USER, GATEWAY = "auth-service", "user-service", "api-gateway"
PROBLEM, DISCOVERY = "problem-service", "discovery-server"
LEARNING = "learning-service"
SERVICES = (AUTH, USER, GATEWAY)
KEYTOOL = shutil.which("keytool")
TLS = ROOT / "backend/build/tls"


def keytool(password, *args):
    if not KEYTOOL:
        raise RuntimeError("JDK 21 keytool required")
    subprocess.run([KEYTOOL, *args, "-storepass:env", "STORE_PASSWORD", "-storetype", "PKCS12"],
                   check=True, capture_output=True, env={**os.environ, "STORE_PASSWORD": password})


def generate(directory, ports):
    directory.mkdir(mode=0o700, parents=True, exist_ok=False)
    settings = {}
    cert = directory / "ca.pem"
    trust = directory / "trust.p12"
    trust_password = secrets.token_hex(24)
    with tempfile.TemporaryDirectory() as tmp:
        password = secrets.token_hex(32)
        ca = ["-alias", "development", "-keystore", str(Path(tmp) / "issuer.p12")]
        keytool(password, "-genkeypair", *ca, "-keyalg", "RSA", "-dname", "CN=CodeChallenging Local",
                "-ext", "bc:c", "-ext", "ku=keyCertSign", "-validity", "366")
        keytool(password, "-exportcert", *ca, "-rfc", "-file", str(cert))
        root = ["-importcert", "-alias", "development", "-noprompt", "-file", str(cert)]
        keytool(trust_password, *root, "-keystore", str(trust))
        for name, port in ports.items():
            store = directory / (name + ".p12")
            secret = secrets.token_hex(32)
            common = ["-alias", name, "-keystore", str(store)]
            csr = str(Path(tmp) / "service.csr")
            reply = str(Path(tmp) / "service.pem")
            keytool(secret, "-genkeypair", *common, "-keyalg", "RSA", "-dname", "CN=" + name)
            keytool(secret, "-certreq", *common, "-file", csr)
            keytool(password, "-gencert", *ca, "-infile", csr, "-outfile", reply, "-validity", "365",
                    "-ext", "EKU=serverAuth", "-ext", f"SAN=ip:127.0.0.1,dns:localhost,dns:{name}")
            keytool(secret, *root, "-keystore", str(store))
            keytool(secret, "-importcert", *common, "-file", reply, "-noprompt")
            store.chmod(0o600)
            env = settings[name] = dict(SPRING_PROFILES_ACTIVE="local,observe", SERVER_ADDRESS="127.0.0.1",
                                        SERVER_PORT=str(port), SERVER_SSL_KEY_STORE=store.as_uri(),
                                        SERVER_SSL_KEY_STORE_PASSWORD=secret)
            if name != DISCOVERY:
                env.update(EUREKA_CLIENT_TLS_TRUST_STORE=trust.as_uri(),
                           EUREKA_CLIENT_TLS_TRUST_STORE_PASSWORD=trust_password)
                if DISCOVERY in ports:
                    env["EUREKA_URL"] = f"https://127.0.0.1:{ports[DISCOVERY]}/eureka/"
                else:
                    # Three-process fixture with a static Spring discovery registry.
                    env.update(EUREKA_CLIENT_ENABLED="false", EUREKA_CLIENT_TLS_ENABLED="false")
                    env["SPRING_APPLICATION_JSON"] = json.dumps({
                        "spring.cloud.discovery.client.simple.instances." + service + "[0].uri":
                            f"https://127.0.0.1:{ports[service]}" for service in (AUTH, USER)})
            if name == GATEWAY:
                env["IDENTITY_PEER_CERT"] = cert.as_uri()
    for name, key in [(USER, "IDENTITY_USER_SECRET"), (GATEWAY, "IDENTITY_GATEWAY_SECRET"),
                      (PROBLEM, "IDENTITY_PROBLEM_SECRET"), (LEARNING, "IDENTITY_LEARNING_SECRET")]:
        if name in settings:
            settings[AUTH][key] = settings[name][key] = secrets.token_hex(32)
    if PROBLEM in settings:
        settings[PROBLEM]["PROBLEM_CURSOR_SECRET"] = secrets.token_hex(32)
    if LEARNING in settings:
        settings[LEARNING]["LEARNING_RESPONSE_SECRET"] = secrets.token_hex(32)
    return settings


def read(path):
    return dict(line.split("=", 1) for line in path.read_text(encoding="utf-8-sig").splitlines()
                if "=" in line and not line.startswith("#"))


def setup():
    modules = {m.name: m for m in (ROOT / "backend").iterdir() if (m / "pom.xml").is_file()}
    base = {name: read(m / ".env.local") for name, m in modules.items()}
    if TLS.exists():
        raise SystemExit("Existing TLS directory kept. Check local certificates before rotation.")
    settings = generate(TLS, {name: int(c["SERVER_PORT"]) for name, c in base.items()})
    aliases = {"DB_USERNAME": "SPRING_DATASOURCE_USERNAME", "DB_PASSWORD": "SPRING_DATASOURCE_PASSWORD",
               "AMQP_USER": "SPRING_RABBITMQ_USERNAME", "AMQP_PASSWORD": "SPRING_RABBITMQ_PASSWORD",
               "AMQP_VHOST": "SPRING_RABBITMQ_VIRTUAL_HOST"}
    for name, module in modules.items():
        path = module / ".env.local"
        current = base[name]
        legacy = read(module / ".env.identity") if (module / ".env.identity").exists() else {}
        additions = settings[name]
        for key in additions:
            if (key.startswith("IDENTITY_") and key.endswith("_SECRET")) or key in ("PROBLEM_CURSOR_SECRET", "LEARNING_RESPONSE_SECRET"):
                additions[key] = current.get(key) or legacy.get(key) or additions[key]
        if name == AUTH and not current.get("AUTH_ORIGIN"):
            additions["AUTH_ORIGIN"] = legacy.get("AUTH_ORIGIN") or f"https://localhost:{base[GATEWAY]['SERVER_PORT']}"
        lines = []
        for line in path.read_text(encoding="utf-8-sig").splitlines():
            key, sep, value = line.partition("=")
            if sep and key in aliases:
                if aliases[key] in current:
                    continue
                key = aliases[key]
                line = key + "=" + value
            lines.append(key + "=" + additions.pop(key) if key in additions else line)
        lines.extend(f"{key}={value}" for key, value in additions.items())
        path.write_text("\n".join(lines) + "\n", encoding="utf-8")
        path.chmod(0o600)
        print(name, "updated .env.local")


if __name__ == "__main__":
    setup()
