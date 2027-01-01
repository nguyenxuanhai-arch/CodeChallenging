import assert from "node:assert/strict";
import test from "node:test";
import { detect, plan, groups, services, summary, verifyModules } from "./ci.mjs";
import { execFileSync } from "node:child_process";
import { mkdtempSync, mkdirSync, renameSync, rmSync, writeFileSync, unlinkSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";

test("real Git ranges keep earlier PR changes, both rename paths and deletions", () => {
  const cwd = process.cwd();
  const repo = mkdtempSync(join(tmpdir(), "cc124-"));
  const git = (...args) => execFileSync("git", args, { encoding: "utf8" }).trim();
  function commit() {
    git("add", "-A");
    git("-c", "user.name=Fixture", "-c", "user.email=fixture@example.invalid",
      "commit", "--no-gpg-sign", "-qm", "fixture");
    return git("rev-parse", "HEAD");
  }
  try {
    process.chdir(repo);
    git("init", "-q");
    mkdirSync("frontend");
    mkdirSync("backend/auth-service", { recursive: true });
    writeFileSync("README.md", "a");
    writeFileSync("frontend/client.js", "a");
    const base = commit();
    renameSync("frontend/client.js", "backend/auth-service/new.java");
    const moved = commit();
    writeFileSync("README.md", "b");
    const docs = commit();
    assert.deepEqual(detect("push", moved, docs).jobs, []);
    const pr = detect("pull_request", base, docs);
    assert.ok(pr.jobs.includes("frontend") && pr.modules.includes("auth-service"));
    unlinkSync("backend/auth-service/new.java");
    assert.ok(detect("push", docs, commit()).modules.includes("auth-service"));
    assert.deepEqual(detect("workflow_dispatch", base, docs).jobs, groups);

    mkdirSync("docs/design", { recursive: true });
    const path = "docs/design/grades.yaml";
    const api = "openapi: 3.1.0\n";
    const start = git("rev-parse", "HEAD");
    writeFileSync(path, api);
    const added = commit();
    writeFileSync(path, "title: grades\n");
    assert.ok(detect("pull_request", start, added).jobs.includes("contracts"));
    const removed = commit();
    assert.ok(detect("push", added, removed).jobs.includes("contracts"));
    writeFileSync(path, api);
    const restored = commit();
    assert.ok(detect("push", removed, restored).jobs.includes("contracts"));
    renameSync(path, "docs/design/grades.txt");
    const renamed = commit();
    assert.ok(detect("push", restored, renamed).jobs.includes("contracts"));
    renameSync("docs/design/grades.txt", path);
    const back = commit();
    assert.ok(detect("push", renamed, back).jobs.includes("contracts"));
    unlinkSync(path);
    assert.ok(detect("push", back, commit()).jobs.includes("contracts"));
  } finally {
    process.chdir(cwd);
    rmSync(repo, { recursive: true, force: true });
  }
});

test("documentation and executable docs", () => {
  assert.deepEqual(plan(["docs/README.md"]).jobs, []);
  assert.deepEqual(plan(["docs/design/regression.cjs"]).jobs, ["prototype"]);
});

test("matrix evidence must cover every selected service on the tested SHA", () => {
  const report = module => ({ module, sha: "head", tests: 1, failures: 0, skipped: 0, errors: 0 });
  verifyModules(services, "head", report);
  assert.throws(() => verifyModules(services, "head", name => name === "auth-service" ? null : report(name)));
  assert.throws(() => verifyModules(services, "old", report));
  assert.throws(() => verifyModules(services, "head", name => ({ ...report(name), skipped: 1 })));
});
test("client, service, migration and combined scopes", () => {
  assert.deepEqual(plan(["frontend/src/a.js"]).jobs, ["frontend", "contracts"]);
  const result = plan(["backend/auth-service/db/migration/V1.sql", "frontend/src/a.js"]);
  assert.deepEqual(result.modules, services.slice(0, 3));
  assert.deepEqual(new Set(result.jobs), new Set(["backend", "frontend", "contracts", "migration"]));
});
test("both sides of move, deletion, shared contract and fallback", () => {
  assert.throws(() => plan(["backend/ai-tutor-service/src/tutor.py"]));
  const catalog = plan(["backend/problem-service/src/main/resources/db/migration/V1__problem_catalog.sql"]);
  assert.ok(catalog.jobs.includes("migration") && catalog.modules.includes("problem-service"));
  const submission = plan(["backend/submission-service/src/main/resources/db/migration/V1__submission.sql"]);
  assert.ok(submission.jobs.includes("migration") && submission.modules.includes("submission-service"));
  const judging = plan(["backend/judging-service/src/main/resources/db/migration/V1__judging_inbox.sql"]);
  assert.ok(judging.jobs.includes("migration") && judging.modules.includes("judging-service"));
  const classroom = plan(["backend/learning-service/src/main/resources/db/migration/V1__classroom.sql"]);
  assert.ok(classroom.jobs.includes("migration") && classroom.modules.includes("learning-service"));
  assert.throws(() => plan(["backend/gateway-service/src/main/resources/db/migration/V1.sql"]),
    /Missing database upgrade fixture for gateway-service/);
  const old = "backend/submission-service/removed.java";
  assert.ok(plan([old]).modules.includes("judging-service"));
  assert.ok(plan([old, "frontend/new.js"]).jobs.includes("frontend"));
  assert.deepEqual(plan(["backend/contracts/events/v1/events.schema.json"]).modules, services);
  for (const paths of [undefined, [], ["unknown"], [".github/workflows/ci.yml"]])
    assert.deepEqual(plan(paths, () => ["{}"]).jobs, groups);
});
test("summary rejects missing, skipped, cancelled or failed required jobs", () => {
  const needs = Object.fromEntries(groups.map(g => [g, { result: "skipped" }]));
  for (const job of ["detect-changes", "repository-quality"]) needs[job] = { result: "success" };
  const passed = jobs => summary(jobs, needs).every(row => row.ok);
  assert.ok(passed([]));
  for (const result of ["skipped", "cancelled", "failure", undefined]) {
    needs.backend = { result };
    assert.equal(passed(["backend"]), false);
  }
  needs.backend.result = "success";
  assert.ok(passed(["backend"]));
  needs["detect-changes"].result = "failure";
  assert.equal(passed(["backend"]), false);
  assert.throws(() => summary(["other"], needs));
});
