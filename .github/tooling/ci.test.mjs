import assert from "node:assert/strict";
import test from "node:test";
import { plan, groups, services, summary } from "./ci.mjs";

test("documentation and executable docs", () => {
  assert.deepEqual(plan(["docs/README.md"]).jobs, []);
  assert.deepEqual(plan(["docs/design/regression.cjs"]).jobs, ["prototype"]);
});
test("client, service, migration and combined scopes", () => {
  assert.deepEqual(plan(["frontend/src/a.js"]).jobs, ["frontend", "contracts"]);
  const result = plan(["backend/auth-service/db/migration/V1.sql", "frontend/src/a.js"]);
  assert.deepEqual(result.modules, services.slice(0, 3));
  assert.deepEqual(new Set(result.jobs), new Set(["backend", "frontend", "contracts", "migration"]));
});
test("both sides of move, deletion, shared contract and fallback", () => {
  const old = "backend/submission-service/removed.java";
  assert.ok(plan([old]).modules.includes("judging-service"));
  assert.ok(plan([old, "frontend/new.js"]).jobs.includes("frontend"));
  assert.deepEqual(plan(["backend/contracts/events/v1/events.schema.json"]).modules, services);
  for (const paths of [undefined, [], ["unknown"], [".github/workflows/ci.yml"]])
    assert.deepEqual(plan(paths).jobs, groups);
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
