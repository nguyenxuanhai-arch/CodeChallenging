"""Check approved examples or changed sources without rewriting the checkout."""
import argparse
import os
from pathlib import Path
import shutil
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
WEB = ROOT / "frontend"
QUALITY_DIR = "tools/java-quality"
QUALITY = ROOT / QUALITY_DIR
NPM = "npm.cmd" if os.name == "nt" else "npm"
WRAPPER = ROOT / "backend/auth-service" / ("mvnw.cmd" if os.name == "nt" else "mvnw")
MVN = [str(WRAPPER)] if os.name == "nt" else ["sh", str(WRAPPER)]


def run(cmd, cwd, marker=None):
    result = subprocess.run(cmd, cwd=cwd, text=True, stdout=subprocess.PIPE,
                            stderr=subprocess.STDOUT)
    if marker is None:
        if result.returncode:
            raise SystemExit(result.stdout or "Command failed")
        print(result.stdout)
    elif result.returncode == 0 or marker not in result.stdout:
        raise SystemExit(f"Expected rejection containing {marker}\n{result.stdout}")
    else:
        print(f"PASS: rejected fixture ({marker})", flush=True)


def check_java(files, examples):
    with tempfile.TemporaryDirectory() as tmp:
        project = Path(tmp)
        for name in ("pom.xml", "checkstyle.xml"):
            shutil.copy(QUALITY / name, project)
        src = project / "src/main/java"
        for path in files:
            target = src / path.relative_to(ROOT)
            target.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy(path, target)
        base = MVN + ["-B", "-ntp", "-f", str(project / "pom.xml")]
        run(base + ["spotless:check", "checkstyle:check"], WRAPPER.parent)
        if examples:
            bad = src / "Bad.java"
            bad.write_text("class Bad{int value;}\n", encoding="utf-8")
            run(base + ["spotless:check"], WRAPPER.parent, "format violations")
            bad.write_text("import sun.misc.Unsafe;\nclass Bad {}\n", encoding="utf-8")
            run(base + ["checkstyle:check"], WRAPPER.parent, "IllegalImport")


def check_web(files, examples):
    paths = [path.relative_to(WEB).as_posix() for path in files]
    lint = [p for p in paths if p.endswith((".js", ".jsx", ".mjs", ".cjs"))]
    if lint:
        run([NPM, "run", "lint", "--", *lint], WEB)
    run([NPM, "run", "format:check", "--", *paths], WEB)
    if examples:
        with tempfile.TemporaryDirectory(prefix="quality-", dir=WEB / "src") as tmp:
            bad = Path(tmp) / "Bad.js"
            path = bad.relative_to(WEB).as_posix()
            bad.write_text("export const value={a:1}\n", encoding="utf-8")
            run([NPM, "run", "format:check", "--", path], WEB, "Code style issues")
            bad.write_text("import { useState } from 'react';\n"
                           "export function Bad({ok}) { if (ok) useState(1); return null; }\n",
                           encoding="utf-8")
            run([NPM, "run", "lint", "--", path], WEB, "react-hooks/rules-of-hooks")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("scope", choices=["web", "java", "both"])
    parser.add_argument("--base", help="Compare the PR merge base with a clean HEAD")
    args = parser.parse_args()
    if args.base:
        diff = subprocess.check_output(["git", "diff", "--name-only", "-z",
                                        "--diff-filter=ACMRT", args.base + "...HEAD"],
                                       cwd=ROOT)
        names = [os.fsdecode(p) for p in diff.split(b"\0") if p]
    else:
        names = [f"{QUALITY_DIR}/src/main/java/quality/Sample.java",
                 "frontend/src/pages/ExerciseList.test.js"]
    java, web = [], []
    for name in names:
        path = ROOT / name
        if (name.startswith(("backend/", f"{QUALITY_DIR}/"))
                and "/src/" in name and name.endswith(".java")):
            java.append(path)
        elif name.startswith("frontend/src/") and path.suffix in {
                ".js", ".jsx", ".cjs", ".mjs", ".css", ".json"}:
            web.append(path)
        else:
            continue
        if path.is_symlink() or not path.is_file() or path.resolve() != path:
            raise SystemExit(f"Invalid source path: {name}")
    for scope, files, check in [("web", web, check_web), ("java", java, check_java)]:
        if args.scope in (scope, "both"):
            print(f"{scope}: {len(files)} source(s)", flush=True)
            if not files and not args.base:
                raise SystemExit(f"Missing {scope} example")
            if files:
                check(files, not args.base)


if __name__ == "__main__":
    main()
