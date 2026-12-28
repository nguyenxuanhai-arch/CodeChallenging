import assert from "node:assert/strict";
import test from "node:test";
import { collect, compare } from "./e07.mjs";

test("E07 rejects missing test version and a one-point difference", () => {
  const manifest = collect();
  manifest.status = "ready";
  Object.assign(manifest.fixture, { datasetDigest: "a".repeat(64), problemVersionId: "p1", testSuiteVersionId: "t1" });
  for (const key in manifest.runtimeArtifacts) manifest.runtimeArtifacts[key] = "fixture";
  for (const key in manifest.evidence) manifest.evidence[key] = key;
  Object.assign(manifest.ai, { adapterRevision: "a", modelVersion: "m", promptVersion: "p" });
  const a = { environment: "A", manifest, results: {}, ai: { rubric: true, permissions: true, variation: true } };
  for (let i = 1; i <= 6; i++) a.results["T" + i] = { receipt: "r" + i, score: 10, verdict: "AC" };
  const b = structuredClone(a);
  b.environment = "B";
  assert.deepEqual(compare(a, b), []);
  b.results.T1.score--;
  assert.deepEqual(compare(a, b), ["T1"]);
  b.results.T1.score++;
  for (const invalid of [null, "", "   ", "\t\n", "\u00a0", undefined]) {
    a.manifest.fixture.testSuiteVersionId = b.manifest.fixture.testSuiteVersionId = invalid;
    assert.ok(compare(a, b).includes("Missing or different locked inputs"));
  }
});
