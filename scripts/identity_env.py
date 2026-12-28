"""Create isolated, opt-in HTTPS settings for Auth, User and Gateway."""
import os
from pathlib import Path
import secrets
import shutil
import subprocess

ROOT = Path(__file__).resolve().parents[1]
AUTH, USER, GATEWAY = "auth-service", "user-service", "api-gateway"
SERVICES = (AUTH, USER, GATEWAY)
KEYTOOL = shutil.which("keytool")


def generate(directory, ports):
    if not KEYTOOL:
        raise RuntimeError("JDK 21 keytool required")
    directory.mkdir(mode=0o700, parents=True, exist_ok=False)
    settings = {}
    certs = {}
    for name in SERVICES:
        store = directory / (name + ".p12")
        cert = directory / (name + ".pem")
        password = secrets.token_hex(32)
        common = ["-alias", name, "-storetype", "PKCS12", "-keystore", str(store),
                  "-storepass:env", "STORE_PASSWORD"]
        for action in [["-genkeypair", "-keyalg", "RSA", "-keysize", "2048", "-validity", "90",
                        "-dname", "CN=" + name, "-ext", "SAN=ip:127.0.0.1,dns:localhost"],
                       ["-exportcert", "-rfc", "-file", str(cert)]]:
            subprocess.run([KEYTOOL, *action, *common], check=True, capture_output=True,
                           env={**os.environ, "STORE_PASSWORD": password})
        store.chmod(0o600)
        certs[name] = cert.as_uri()
        settings[name] = dict(SPRING_PROFILES_ACTIVE="local,identity", SERVER_ADDRESS="127.0.0.1",
                              SERVER_PORT=str(ports[name]), IDENTITY_TLS_STORE=store.as_uri(),
                              IDENTITY_TLS_PASSWORD=password)
    for name, key in [(USER, "IDENTITY_USER_SECRET"), (GATEWAY, "IDENTITY_GATEWAY_SECRET")]:
        settings[AUTH][key] = settings[name][key] = secrets.token_hex(32)
        settings[name]["IDENTITY_AUTH_URL"] = f"https://127.0.0.1:{ports[AUTH]}"
        settings[name]["IDENTITY_PEER_CERT"] = certs[AUTH]
    for name in (AUTH, GATEWAY):
        settings[name]["IDENTITY_USER_URL"] = f"https://127.0.0.1:{ports[USER]}"
    settings[GATEWAY]["IDENTITY_USER_CERT"] = certs[USER]
    settings[AUTH]["IDENTITY_PEER_CERT"] = certs[USER]
    return settings


def setup():
    modules = {name: ROOT / "backend" / name for name in SERVICES}
    if any((module / ".env.identity").exists() for module in modules.values()):
        raise SystemExit("Existing .env.identity files kept. Move all three aside before rotating.")
    base = {}
    for name, module in modules.items():
        lines = (module / ".env.local").read_text(encoding="utf-8-sig").splitlines()
        base[name] = dict(line.split("=", 1) for line in lines if "=" in line and not line.startswith("#"))
    ports = {name: int(config["SERVER_PORT"]) for name, config in base.items()}
    settings = generate(ROOT / "backend/build" / ("identity-" + secrets.token_hex(5)), ports)
    for name, module in modules.items():
        path = module / ".env.identity"
        with path.open("x", encoding="utf-8") as out:
            path.chmod(0o600)
            for key, value in {**base[name], **settings[name]}.items():
                out.write(f"{key}={value}\n")
        print(name, "created .env.identity")


if __name__ == "__main__":
    setup()
