import { test } from "node:test";
import assert from "node:assert/strict";
import { execFileSync, spawnSync } from "node:child_process";
import { mkdirSync, mkdtempSync, readFileSync, writeFileSync, rmSync } from "node:fs";
import os from "node:os";
import path from "node:path";
import { fileURLToPath } from "node:url";

const script = fileURLToPath(new URL("./check-whitespace.mjs", import.meta.url));
const zero = "0".repeat(40);

function fixture(t, legacy = "baseline\n") {
  const parent = os.tmpdir();
  const cwd = mkdtempSync(path.join(parent, "cc-whitespace-"));
  t.after(() => {
    assert.equal(path.dirname(cwd), parent);
    assert.ok(path.basename(cwd).startsWith("cc-whitespace-"));
    rmSync(cwd, { recursive: true, force: true });
  });
  const git = (...args) => execFileSync("git", args, { cwd, encoding: "utf8" }).trim();
  git("init", "--quiet", "--initial-branch=feature");
  git("config", "user.name", "Fixture");
  git("config", "user.email", "fixture@example.invalid");
  git("config", "commit.gpgsign", "false");
  git("config", "core.autocrlf", "false");
  function commit(name, content) {
    writeFileSync(path.join(cwd, name), content);
    git("add", "--", name);
    git("commit", "--quiet", "-m", name);
    return git("rev-parse", "HEAD");
  }
  const base = commit("legacy.txt", legacy);
  const run = (env = {}) => spawnSync(process.execPath, [script], {
    cwd, encoding: "utf8",
    env: { ...process.env, CHECK_EVENT: "push", CHECK_BRANCH: "feature", BASE_SHA: zero, ...env },
  });
  return { git, commit, base, run };
}

test("Maven wrapper accepts raw CRLF but still rejects whitespace before CR", (t) => {
  const f = fixture(t);
  const attrs = readFileSync(new URL("../../.gitattributes", import.meta.url), "utf8");
  const base = f.commit(".gitattributes", attrs);
  const wrapper = "backend/example/mvnw.cmd";
  mkdirSync(path.join(f.git("rev-parse", "--show-toplevel"), "backend/example"), { recursive: true });
  f.commit(wrapper, "@echo off\r\n");
  assert.equal(f.run({ BASE_SHA: base }).status, 0);
  f.commit(wrapper, "@echo off \r\n");
  f.commit("backend/example/other.cmd", "@echo off\r\n");
  const result = f.run({ BASE_SHA: base });
  assert.equal(result.status, 2);
  assert.match(result.stdout, /mvnw\.cmd:1: trailing whitespace/);
  assert.match(result.stdout, /other\.cmd:1: trailing whitespace/);
});

test("initial multi-commit push catches whitespace from an earlier commit", (t) => {
  const f = fixture(t);
  f.git("update-ref", "refs/remotes/origin/develop", f.base);
  f.commit("bad.txt", "bad \n");
  f.commit("clean.txt", "clean\n");
  assert.equal(f.git("show", "--format=", "--check", "HEAD"), "");
  const result = f.run();
  assert.equal(result.status, 2);
  assert.match(result.stdout, /bad.txt:1: trailing whitespace/);
});

test("initial push ignores unchanged legacy whitespace", (t) => {
  const f = fixture(t, "legacy \n");
  f.git("update-ref", "refs/remotes/origin/develop", f.base);
  f.commit("first.txt", "first\n");
  f.commit("second.txt", "second\n");
  assert.equal(f.run().status, 0);
});

test("existing push checks the complete before-to-HEAD range", (t) => {
  const f = fixture(t);
  f.commit("bad.txt", "bad \n");
  f.commit("clean.txt", "clean\n");
  assert.equal(f.run({ BASE_SHA: f.base }).status, 2);
});

test("PR compares with merge-base even if its target has advanced", (t) => {
  const f = fixture(t);
  f.commit("feature.txt", "clean\n");
  f.git("switch", "--quiet", "-c", "target", f.base);
  const target = f.commit("target.txt", "unrelated \n");
  f.git("switch", "--quiet", "feature");
  assert.equal(f.run({ CHECK_EVENT: "pull_request", BASE_SHA: target }).status, 0);
});

test("new develop branch falls back to main rather than its own remote ref", (t) => {
  const f = fixture(t, "legacy \n");
  f.git("update-ref", "refs/remotes/origin/main", f.base);
  const head = f.commit("bad.txt", "bad \n");
  f.git("update-ref", "refs/remotes/origin/develop", head);
  assert.equal(f.run({ CHECK_BRANCH: "develop" }).status, 2);
});

test("repository without baseline refs checks against the empty tree", (t) => {
  const f = fixture(t, "new whitespace \n");
  assert.equal(f.run().status, 2);
});

test("unknown supplied base fails rather than silently narrowing the range", (t) => {
  const f = fixture(t);
  assert.equal(f.run({ BASE_SHA: "1".repeat(40) }).status, 1);
});

test("manual run uses the integration baseline and detects earlier changes", (t) => {
  const f = fixture(t);
  f.git("update-ref", "refs/remotes/origin/develop", f.base);
  f.commit("bad.txt", "bad \n");
  f.commit("clean.txt", "clean\n");
  assert.equal(f.run({ CHECK_EVENT: "workflow_dispatch", BASE_SHA: "" }).status, 2);
});
