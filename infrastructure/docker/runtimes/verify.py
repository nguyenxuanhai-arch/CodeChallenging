"""CC-76: only the reviewed synthetic fixtures. Never accept submissions here."""
import argparse
from datetime import datetime, timezone
from uuid import uuid4
from concurrent.futures import ThreadPoolExecutor
from hashlib import sha256
import json
from pathlib import Path
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[3]
SERVICE = ROOT / "backend/judging-service"
CONFIG = SERVICE / "src/main/resources/runtimes.json"
LOCK = CONFIG.with_name("runtime-lock.json")
CASES = SERVICE / "src/test/resources/runtime-cases.json"
OUTPUT = SERVICE / "target/runtime"
CONFIG_DATA = json.loads(CONFIG.read_bytes())
LIMIT = CONFIG_DATA["limits"]
PROFILES = CONFIG_DATA["profiles"]
INPUTS = {"AC": "2 3\n", "WA": "2 3\n", "MATH": "25\n"}
EXPECTED = {"AC": "5\n", "WA": "0\n", "UTF8": "Việt\n", "EMPTY": "false\n", "MATH": "5\n"}


def digest(path):
    return "sha256:" + sha256(path.read_bytes().replace(b"\r\n", b"\n")).hexdigest()


def docker(*args, stdin="", check=True):
    return subprocess.run(["docker", *args], input=stdin.encode(), capture_output=True,
                          timeout=65, check=check)


def container(image, memory, *args, mount=None, **options):
    flags = ["--network=none", "--read-only", "--cap-drop=ALL", "--security-opt=no-new-privileges",
             "--user=65534:65534", "--cpus=1", f"--pids-limit={LIMIT['processes']}",
             f"--memory={memory}m", f"--memory-swap={memory}m",
             "--tmpfs", f"/tmp:rw,nosuid,nodev,size={LIMIT['tempMiB']}m"]
    if mount:
        flags.extend(["--mount", mount])
    return docker("run", "--rm", "-i", *flags, image, *args, **options)


def inspect_profiles(candidate=False):
    artifacts, versions = {}, {}
    locked = None if candidate else json.loads(LOCK.read_bytes())
    if locked and (digest(CONFIG) != locked["configuration"] or digest(CASES) != locked["fixtures"]):
        raise ValueError("Profile or fixture drift")
    for lang, profile in PROFILES.items():
        tag = "cc-runtime-" + profile["target"] + ":1"
        image = json.loads(docker("image", "inspect", tag).stdout)[0]
        if (image["Os"], image["Architecture"]) != ("linux", "amd64"):
            raise ValueError(tag)
        artifacts[lang] = image["Id"]
        if locked and image["Id"] != locked["runtimeArtifacts"][lang]:
            raise ValueError("Image drift before execution: " + lang)
        tools = [profile["prepare"][0]]
        if lang == "JAVA":
            tools.append("java")
        lines = []
        for tool in tools:
            result = container(image["Id"], 512, tool, "--version")
            lines.append((result.stdout + result.stderr).decode().splitlines()[0])
        versions[lang] = " / ".join(lines)
    return {"runtimeArtifacts": artifacts, "toolchains": versions,
            "configuration": digest(CONFIG), "fixtures": digest(CASES)}


def verify(job):
    lang, case, source, lock, engine, run_id = job
    profile = PROFILES[lang]
    image = lock["runtimeArtifacts"][lang]
    with tempfile.TemporaryDirectory(dir=OUTPUT) as folder:
        work = Path(folder)
        work.chmod(0o777)
        (work / profile["source"]).write_bytes(source.encode())
        mount = f"type=bind,source={work},target=/work"
        build = container(image, LIMIT["prepareMiB"], "timeout", "-k", "1",
                          str(LIMIT["prepareSeconds"]), *profile["prepare"], mount=mount, check=False)
        run = None
        if case == "CE":
            marker = b"SyntaxError" if lang == "PYTHON" else b"error:"
            ok = build.returncode == 1 and marker in build.stderr
        elif build.returncode:
            raise RuntimeError((lang, case, "prepare", build.returncode, build.stderr[:250]))
        else:
            run = container(image, LIMIT["memoryMiB"], "timeout", "-k", "1",
                            str(LIMIT["wallMs"] / 1000), *profile["run"], mount=mount + ",readonly",
                            stdin=INPUTS.get(case, ""), check=False)
            if case == "OUTPUT":
                ok = run.returncode == 0 and run.stdout == b"x" * (LIMIT["outputBytes"] + 1)
            elif case == "MEMORY":
                # Exit 137 alone is not an authoritative MLE verdict.
                ok = (run.returncode == 137 or
                      (lang == "JAVA" and run.returncode == 1 and b"OutOfMemoryError" in run.stderr) or
                      (lang == "PYTHON" and run.returncode == 1 and b"MemoryError" in run.stderr) or
                      (lang in ("C", "CPP") and run.returncode == 42))
            elif case == "TLE":
                ok = run.returncode == 124
            elif case == "RE":
                ok = run.returncode == (7 if lang in ("C", "CPP") else 1)
                if lang in ("JAVA", "PYTHON"):
                    ok &= b"RuntimeException" in run.stderr or b"RuntimeError" in run.stderr
            else:
                ok = run.returncode == 0 and run.stdout == EXPECTED[case].encode()
            if not ok:
                raise RuntimeError((lang, case, run.returncode, run.stderr[:250]))
        if not ok:
            raise RuntimeError((lang, case, "expected syntax error", build.returncode))
        print(lang, case, "OK", flush=True)
        return {"runId": run_id, "language": lang, "case": case, "image": image, "toolchain": lock["toolchains"][lang],
                "configuration": lock["configuration"], "version": CONFIG_DATA["version"],
                "testSetVersion": lock["fixtures"], "engineRevision": engine,
                "prepareExit": build.returncode, "runExit": None if run is None else run.returncode,
                "outputBytes": None if run is None else len(run.stdout) + len(run.stderr),
                "stdout": run.stdout.decode() if case in EXPECTED else None}


def main():
    parser = argparse.ArgumentParser()
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--candidate", action="store_true")
    mode.add_argument("--repeat", action="store_true")
    args = parser.parse_args()
    OUTPUT.mkdir(parents=True, exist_ok=True)
    lock = inspect_profiles(args.candidate)
    if args.candidate:
        (OUTPUT / "candidate.json").write_text(json.dumps(lock, indent=2) + "\n", encoding="utf8")
        print(lock)
        return
    if lock != json.loads(LOCK.read_bytes()):
        raise ValueError("Runtime, profile or fixture drift")
    first = execute(lock)
    if args.repeat:
        second = execute(inspect_profiles())
        compare(first, second)
        print("Matched", first["id"], second["id"])


def execute(lock):
    if lock != json.loads(LOCK.read_bytes()):
        raise ValueError("Runtime, profile or fixture drift")
    engine = docker("version", "--format", "{{.Server.Version}}").stdout.decode().strip()
    batch = uuid4().hex
    print("Batch", batch, flush=True)
    jobs = [(lang, name, src, lock, engine, str(uuid4())) for lang, cases in json.loads(CASES.read_bytes()).items()
            for name, src in cases.items()]
    with ThreadPoolExecutor(max_workers=3) as pool:
        evidence = list(pool.map(verify, jobs))
    report = {"id": batch, "finished": datetime.now(timezone.utc).isoformat(),
              "engine": "docker-smoke", "lock": lock, "results": evidence}
    for name in (batch, "report"):
        (OUTPUT / (name + ".json")).write_text(json.dumps(report, indent=2), encoding="utf8")
    return report


def compare(first, second):
    if first["id"] == second["id"] or first["lock"] != second["lock"]:
        raise ValueError("Need distinct runs with identical locks")
    ids = [row["runId"] for report in (first, second) for row in report["results"]]
    if len(ids) != len(set(ids)):
        raise ValueError("Duplicate runtime run ID")

    def normalized(report):
        return [{k: v for k, v in row.items() if k != "runId"} for row in report["results"]]

    if not first["results"] or normalized(first) != normalized(second):
        raise ValueError("Runtime evidence differs")


if __name__ == "__main__":
    main()
