import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { readFileSync } from "node:fs";
import test from "node:test";
import Ajv2020 from "ajv/dist/2020.js";
import addFormats from "ajv-formats";
import { checkoutContents, contractFile, plan } from "./ci.mjs";
import { fileURLToPath } from "node:url";
import { resolve } from "node:path";

const contracts = new URL("../../backend/contracts/", import.meta.url);
const readJson = (path) => JSON.parse(readFileSync(new URL(path, contracts), "utf8"));
const contractCatalog = readJson("catalog.json");
const catalog = contractCatalog.http;
const publicContract = readJson(catalog.file);
const httpMethods = new Set(["get", "post", "put", "patch", "delete", "head", "options", "trace"]);
const routesByTag = {
  Submission: /^\/api\/v1\/submissions(?:\/|$)/u,
  Auth: /^\/api\/v1\/auth\//u,
  Problem: /^\/api\/v1\/problems(?:\/|$)/u,
};

function checkPublicScope(document) {
  assert.equal(Object.keys(document.webhooks ?? {}).length, 0, "Bundle public không khai báo webhook");
  const expected = new Map();
  for (const group of catalog.groups) {
    assert.ok(Object.hasOwn(routesByTag, group.tag), `Nhóm ngoài phạm vi CC-55: ${group.tag}`);
    for (const [operationId, route] of Object.entries(group.operations)) {
      assert.ok(!expected.has(operationId), `operationId trùng trong danh mục: ${operationId}`);
      expected.set(operationId, { route, tag: group.tag });
    }
  }

  const operations = new Map();
  const expectedPaths = new Set([...expected.values()].map(({ route }) => route.split(" ")[1]));
  for (const [path, pathItem] of Object.entries(document.paths)) {
    assert.ok(expectedPaths.has(path), `Đường dẫn ngoài danh mục: ${path}`);
    assert.ok(!Object.hasOwn(pathItem, "$ref"), `Đường dẫn phải khai báo thao tác trực tiếp: ${path}`);
    for (const [method, operation] of Object.entries(pathItem)) {
      if (!httpMethods.has(method)) continue;
      const route = `${method.toUpperCase()} ${path}`;
      const entry = expected.get(operation.operationId);
      assert.ok(entry, `Thao tác ngoài danh mục: ${route}`);
      assert.ok(!operations.has(operation.operationId), `operationId trùng: ${operation.operationId}`);
      assert.equal(route, entry.route, `Route lệch danh mục: ${operation.operationId}`);
      assert.match(path, routesByTag[entry.tag]);
      assert.deepEqual(operation.tags, [entry.tag]);
      assert.equal(operation["x-audience"], "client", `Sai đối tượng của ${route}`);
      assert.equal(Object.keys(operation.callbacks ?? {}).length, 0, `Thao tác không khai báo callback: ${route}`);
      assert.ok(operation["x-traceability"]?.length, `Thiếu mã truy vết của ${route}`);
      operations.set(operation.operationId, operation);
    }
  }
  assert.deepEqual([...operations.keys()].sort(), [...expected.keys()].sort(), "Thiếu thao tác từ danh mục");
  return operations;
}

function assertLocalReferences(document) {
  // The bundle must be self-contained before the linter attempts to resolve references.
  JSON.stringify(document, (key, value) => {
    if (key === "$ref") assert.match(value, /^#\/components\//u, `Tham chiếu ngoài bundle: ${value}`);
    return value;
  });
}

test("Bundle public khớp danh mục, nhóm đối tượng và các phiên bản D21", () => {
  assert.equal(catalog.audience, "client");
  assert.equal(publicContract.openapi, catalog.formatVersion);
  assert.equal(publicContract.info.version, catalog.documentVersion);
  assert.equal(publicContract["x-http-major-version"], catalog.majorVersion);
  assertLocalReferences(publicContract);
  const operations = checkPublicScope(publicContract);
  assert.deepEqual(operations.get("refreshSession").security, [{ refreshCookie: [] }]);
  assert.deepEqual(operations.get("listProblems").security, [{}, { userBearer: [] }]);
  assert.deepEqual(operations.get("getProblemVersion").security, [{}, { userBearer: [] }]);
  assert.deepEqual(Object.keys(publicContract.components.securitySchemes).sort(), ["refreshCookie", "userBearer"]);
});

test("Phát hiện route ngoài danh mục và thao tác thiếu", () => {
  const extra = structuredClone(publicContract);
  extra.paths["/api/v1/admin/accounts"] = {
    get: { operationId: "listAccounts", "x-audience": "admin" },
  };
  assert.throws(() => checkPublicScope(extra), /ngoài danh mục/u);

  const missing = structuredClone(publicContract);
  delete missing.paths["/api/v1/auth/sessions"].post;
  assert.throws(() => checkPublicScope(missing), /Thiếu thao tác/u);

  const indirect = structuredClone(publicContract);
  indirect.paths["/api/v1/auth/registrations"].$ref = "#/components/pathItems/AdminOnly";
  assert.throws(() => checkPublicScope(indirect), /khai báo thao tác trực tiếp/u);
});

test("Phát hiện tham chiếu ra ngoài bundle trước khi lint", () => {
  assert.throws(() => assertLocalReferences({ $ref: "https://example.test/external.json" }), /ngoài bundle/u);
});

const ajv = new Ajv2020({ allErrors: true, strict: true });
addFormats(ajv);

// Fixture schemas use the same references as OpenAPI, rebased to JSON Schema $defs.
function fixtureSchema(schema) {
  return JSON.parse(JSON.stringify(schema, (key, value) =>
    key === "$ref" ? value.replace(/^#\/components\/schemas\//u, "#/$defs/") : value));
}

const operations = checkPublicScope(publicContract);
const definitions = fixtureSchema(publicContract.components.schemas);
const root = fileURLToPath(new URL("../../", import.meta.url));
const base = process.env.CONTRACT_BASE;
function hasBaseline(sha) {
  assert.match(sha, /^[a-f0-9]{40}$/u);
  const entry = execFileSync("git", ["ls-tree", sha + "^{commit}", "--", "backend/contracts"],
    { cwd: root, encoding: "utf8" });
  return entry.length > 0;
}
const replay = base && hasBaseline(base);
if (base && !replay) console.log("First release: no backend/contracts at " + base + "; checking current contracts only");
const baseline = replay ? previous("fixtures/http.json").filter(f => f.valid) : [];
const current = readJson("fixtures/http.json");
const previousVersion = replay && previous(catalog.file).info.version;

test("Chi tiết đề hiện hành bắt buộc có hai giới hạn dương", () => {
  const sample = current.find(f => f.operationId === "getProblemVersion" && f.valid).data;
  const validate = ajv.compile({ $defs: definitions, $ref: "#/$defs/ProblemDetail" });
  const { limits, ...legacy } = sample;
  assert.ok(validate(sample));
  assert.equal(validate(legacy), false);
  for (const field of ["timeLimitMs", "memoryLimitMiB"]) {
    const incomplete = { ...limits };
    delete incomplete[field];
    assert.equal(validate({ ...sample, limits: incomplete }), false);
    assert.equal(validate({ ...sample, limits: { ...limits, [field]: 0 } }), false);
  }
});

for (const fixture of [...current, ...baseline]) {
  test(fixture.name, () => {
    const operation = operations.get(fixture.operationId);
    assert.ok(operation, `Không tìm thấy ${fixture.operationId}`);
    assert.match(fixture.part, /^(request|response)$/u);
    const message = fixture.part === "request" ? operation.requestBody : operation.responses[fixture.status];
    const schema = message?.content?.["application/json"]?.schema;
    assert.ok(schema, `Thiếu schema JSON cho ${fixture.operationId} ${fixture.part} ${fixture.status ?? ""}`);
    // Archived 1.0.0 responses predate limits. Validate their original shape and
    // replay every other field against the current contract without relaxing it.
    if (previousVersion === "1.0.0" && baseline.includes(fixture)
        && fixture.operationId === "getProblemVersion" && fixture.part === "response" && fixture.status === "200") {
      const old = fixtureSchema(previous(catalog.file).components.schemas);
      assert.ok(ajv.compile({ $defs: old, $ref: "#/$defs/ProblemDetail" })(fixture.data));
      const sample = current.find(f => f.operationId === fixture.operationId && f.valid);
      const upgraded = { limits: sample.data.limits, ...fixture.data };
      assert.ok(ajv.compile({ $defs: definitions, ...fixtureSchema(schema) })(upgraded));
      return;
    }
    const validate = ajv.compile({ $defs: definitions, ...fixtureSchema(schema) });
    assert.equal(validate(fixture.data), fixture.valid, ajv.errorsText(validate.errors));
    if (fixture.keyword) assert.ok(validate.errors?.some(({ keyword }) => keyword === fixture.keyword));
  });
}

test("Mẫu E07 hợp lệ và trỏ đến đúng hợp đồng của đợt này", () => {
  const manifest = readJson("e07/manifest.example.json");
  const validate = ajv.compile(readJson("e07/manifest.schema.json"));
  assert.ok(validate(manifest), ajv.errorsText(validate.errors));
  assert.equal(manifest.status, "template");
  assert.equal(manifest.contract.publicOpenapiFile, catalog.file);
  assert.equal(manifest.contract.openapiFormat, catalog.formatVersion);
  assert.equal(manifest.contract.openapiDocument, catalog.documentVersion);
  assert.equal(manifest.contract.httpMajor, catalog.majorVersion);
});

test("Manifest đánh dấu sẵn sàng phải khóa phiên bản test và đầu vào E07", () => {
  const manifest = readJson("e07/manifest.example.json");
  manifest.status = "ready";
  const validate = ajv.compile(readJson("e07/manifest.schema.json"));
  assert.equal(validate(manifest), false);
  const errors = new Set(validate.errors.map(({ instancePath }) => instancePath));
  for (const field of ["/commitSha", "/contract/openapiArtifactDigest", "/contract/eventSchemas", "/fixture/testSuiteVersionId"]) {
    assert.ok(errors.has(field), `Thiếu lỗi cho ${field}`);
  }
});

const eventCatalog = contractCatalog.events;
const eventSchema = readJson(eventCatalog.file);
const eventFixtures = readJson("fixtures/events-v1.json");

// Each entry has a parser or validator below. A new contract needs its own checks.
const rejudgeFile = "http/v1/rejudges.openapi.json";
test("CC-67 rejudge routes only allow administrative authentication", () => {
  const spec = readJson(rejudgeFile);
  assertLocalReferences(spec);
  assert.deepEqual(spec.security, [{ admin: [] }]);
  assert.equal(spec.components.securitySchemes.admin.scheme, "bearer");
  const routes = Object.entries(spec.paths).flatMap(([path, item]) =>
    Object.entries(item).map(([method, op]) => {
      assert.equal(op.security, undefined);
      return method + " " + path;
    }));
  assert.deepEqual(routes.sort(), [
    "get /api/v1/admin/rejudge-batches/{batchId}",
    "post /api/v1/admin/rejudge-batches",
    "post /api/v1/admin/rejudge-batches/{batchId}/decisions",
  ]);
  const body = spec.paths["/api/v1/admin/rejudge-batches"].post.requestBody.content["application/json"].schema;
  const validate = ajv.compile(body);
  const sample = { receiptIds: ["00000000-0000-4000-8000-000000000041"], evaluationConfigId: "v2", reason: "correction" };
  assert.ok(validate(sample));
  assert.ok(validate({ sourceConfigId: "v1", evaluationConfigId: "v2", reason: "fix" }));
  assert.equal(validate({ ...sample, sourceConfigId: "v1" }), false);
  assert.equal(validate({ ...sample, actor: "admin" }), false);
  assert.equal(validate({ ...sample, receiptIds: [] }), false);
});
const gradeSourceFile = "http/v1/grade-source.openapi.json";
test("CC-67 grade reconciliation is internal and APPLIED requires evidence", () => {
  const doc = readJson(gradeSourceFile);
  assertLocalReferences(doc);
  assert.deepEqual(doc.security, [{ learning: [] }]);
  assert.equal(Object.keys(doc.paths).length, 2);
  for (const [path, item] of Object.entries(doc.paths)) {
    assert.ok(path.startsWith("/internal/v1/submission/labs/{labId}/grade-source"));
    assert.deepEqual(Object.keys(item), ["get"]);
    assert.equal(item.get.security, undefined);
  }
  const validate = ajv.compile(doc.components.schemas.Operation);
  const id = "00000000-0000-4000-8000-000000000041";
  const pending = { labId: "lab", operationId: id, state: "PENDING", sourceSeq: null,
    affectedReceiptIds: [id], appliedResults: [] };
  assert.ok(validate(pending));
  assert.equal(validate({ ...pending, state: "APPLIED" }), false);
  const applied = { ...pending, state: "APPLIED", sourceSeq: 2,
    appliedResults: [{ receiptId: id, judgingRunId: id, resultVersion: 1 }] };
  assert.ok(validate(applied));
  assert.equal(validate({ ...applied, sourceCode: "hidden" }), false);
  assert.equal(validate({ ...applied, state: "CANCELED_FINAL" }), false);
});
const admissionFile = "http/v1/admission.openapi.json";
test("CC-67 D21 admission keeps the submission and pinned assignment references", () => {
  const doc = readJson(admissionFile);
  assertLocalReferences(doc);
  const op = Object.values(doc.paths)[0].put;
  const input = op.requestBody.content["application/json"].examples.boundary.value;
  const permit = op.responses[200].content["application/json"].examples.boundary.value;
  const checkInput = ajv.compile(doc.components.schemas.AdmissionInput);
  const checkPermit = ajv.compile(doc.components.schemas.Admission);
  assert.ok(checkInput(input));
  assert.ok(checkPermit(permit));
  assert.equal(input.operationId, permit.operationId);
  assert.equal(checkInput({ ...input, fingerprint: "invalid" }), false);
  for (const field of ["testSuiteVersionId", "gradingConfigId", "authorizedAt", "scoring", "allowLate"]) {
    const incomplete = { ...permit };
    delete incomplete[field];
    assert.equal(checkPermit(incomplete), false);
  }
});
const adminFile = "http/v1/admin.openapi.json";
const internalFile = "http/v1/internal.openapi.json";

test("CC-66 separates administrator and workload access", () => {
  for (const [file, prefix, scheme, count] of [
    [adminFile, "/api/v1/admin/", "userBearer", 16],
    [internalFile, "/internal/v1/", "workloadBearer", 8],
  ]) {
    const doc = readJson(file);
    const ids = new Set();
    for (const [path, methods] of Object.entries(doc.paths)) {
      assert.ok(path.startsWith(prefix));
      for (const op of Object.values(methods)) {
        assert.deepEqual(op.security, [{ [scheme]: [] }]);
        ids.add(op.operationId);
      }
    }
    assert.equal(ids.size, count);
  }
  for (const name of ["TestSuiteAdmin", "TestCaseInput", "RunnerTestSet", "ProblemDraftInput"])
    assert.equal(publicContract.components.schemas[name], undefined);
});

test("CC-66 validates the ordered test array and rejects missing answers", () => {
  const schemas = readJson(adminFile).components.schemas;
  const validate = ajv.compile({ $defs: fixtureSchema(schemas), $ref: "#/$defs/TestSuiteInput" });
  const item = { input: "", expectedOutput: "", mandatory: true, visibility: "SAMPLE" };
  assert.ok(validate({ reason: "sample", cases: [item] }));
  assert.equal(validate({ reason: "sample", cases: [{ ...item, expectedOutput: undefined }] }), false);
  assert.equal(validate({ reason: "sample", cases: Array(101).fill(item) }), false);
  assert.equal(validate({ reason: "sample", cases: [{ ...item, input: "x".repeat(16001) }] }), false);
  assert.equal(validate({ reason: "sample", cases: [{ ...item, visibility: "PUBLIC" }] }), false);
});

test("CC-66 validates required lease fields and rejects incomplete runner configurations", () => {
  const defs = fixtureSchema(readJson(internalFile).components.schemas);
  const lease = ajv.compile({ $defs: defs, $ref: "#/$defs/AttemptLease" });
  const all = {
    judgingRunId: "run", receiptId: "receipt", runtimeVersionId: "runtime", language: "CPP",
    attemptId: "a", workerId: "w", testSuiteVersionId: "s", problemVersionId: "p",
    timeLimitMs: 1000, memoryLimitBytes: 268435456, leaseGeneration: 1,
    expiresAt: "2030-01-01T12:00:00Z", validUntilClockSource: "SUBMISSION_SERVER",
  };
  assert.ok(lease(all));
  for (const key of Object.keys(all)) assert.equal(lease({ ...all, [key]: undefined }), false, key);
  const runner = ajv.compile({ $defs: defs, $ref: "#/$defs/RunnerTestSet" });
  const old = { attemptId: "a", testSuiteVersionId: "s", problemVersionId: "p", leaseGeneration: 1, cases: [] };
  assert.equal(runner(old), false);
  assert.ok(runner({ ...old, comparatorConfig: {
    comparatorVersionId: "cmp", mode: "TOKEN", versionNo: 1, implementationRef: "D08-D6-v1-TOKEN", comparatorKey: "TOKEN",
  } }));
});

test("CC-66 keeps administrator draft creation distinct from subsequent versions", () => {
  const doc = readJson(adminFile);
  const draft = { title: "Problem", difficulty: "EASY", languages: ["CPP"], timeLimitMs: 1000,
    memoryLimitBytes: 268435456, inputSpec: "input", outputSpec: "output", constraints: "limits",
    topics: [], tags: [], statement: "statement" };
  for (const suffix of ["", "/{problemId}/versions"]) {
    const operation = doc.paths["/api/v1/admin/problems" + suffix].post;
    const schema = operation.requestBody.content["application/json"].schema;
    const check = ajv.compile({ $defs: fixtureSchema(doc.components.schemas), ...fixtureSchema(schema) });
    assert.equal(check(draft), suffix === "");
    assert.ok(check({ ...draft, reason: "updated statement" }));
    assert.equal(check({ ...draft, reason: "updated", memoryLimitBytes: 1048577 }), false);
  }
});

const covered = new Set([adminFile, internalFile, admissionFile, gradeSourceFile, rejudgeFile, "catalog.json", catalog.file, eventCatalog.file,
  "fixtures/http.json", "fixtures/events-v1.json", "e07/manifest.example.json",
  "e07/manifest.schema.json"].map(file => "backend/contracts/" + file));

const workloadFile = "http/v1/auth-workload.openapi.json";
covered.add("backend/contracts/" + workloadFile);

test("CC-163 keeps workload issuance internal and binds a single scope", () => {
  const api = readJson(workloadFile);
  assert.deepEqual(Object.keys(api.paths).sort(), [
    "/internal/v1/accounts/{userId}/classroom-eligibility", "/internal/v1/jwks", "/internal/v1/token",
  ]);
  const eligibility = api.paths["/internal/v1/accounts/{userId}/classroom-eligibility"].get;
  assert.deepEqual(eligibility.security, [{ learningWorkload: [] }]);
  const eligible = ajv.compile(eligibility.responses[200].content["application/json"].schema);
  assert.ok(eligible({ active: true }));
  assert.equal(eligible({ active: true, email: "fixture@example.invalid" }), false);
  assert.equal(api.servers[0].url, "https://auth-service");
  const grant = api.paths["/internal/v1/token"].post;
  assert.deepEqual(grant.security, [{ clientBasic: [] }]);
  assert.equal(api.components.securitySchemes.clientBasic.scheme, "basic");
  const validate = ajv.compile(grant.requestBody.content["application/x-www-form-urlencoded"].schema);
  const form = { grant_type: "client_credentials", scope: "test-suite:read" };
  assert.ok(validate({ ...form, scope: "classroom:account:inspect" }));
  for (const scope of ["session:inspect", "test-suite:read", "lease:inspect", "test-suite:verify", "submission:config", "grade-source:read", "attempt:claim", "attempt-source:read", "attempt-result:write"]) {
    assert.ok(validate({ ...form, scope }));
  }
  for (const extra of [{ workerId: "other" }, { audience: "other" }, { grant_type: "password" },
    { scope: "profile:create" }, { scope: "test-suite:read lease:inspect" }]) {
    assert.equal(validate({ ...form, ...extra }), false);
  }
  const exchange = { grant_type: "urn:ietf:params:oauth:grant-type:token-exchange",
    scope: "submission:admission", subject_token: "fixture",
    subject_token_type: "urn:ietf:params:oauth:token-type:access_token", audience: "learning-service" };
  assert.ok(validate(exchange));
  assert.equal(validate({ ...form, scope: "submission:admission" }), false);
  for (const override of [{ audience: "problem-service" }, { scope: "profile:create" },
    { subject_token_type: "jwt" }, { userId: "other" }, { actor_token: "other" }]) {
    assert.equal(validate({ ...exchange, ...override }), false);
  }
  const token = ajv.compile(grant.responses[200].content["application/json"].schema);
  const reply = { token_type: "Bearer", access_token: "fixture", expires_in: 60 };
  assert.ok(token(reply));
  assert.equal(token({ ...reply, expires_in: 3600 }), false);
  assert.equal(token({ ...reply, secret: "fixture" }), false);
  const keys = ajv.compile(api.paths["/internal/v1/jwks"].get.responses[200].content["application/json"].schema);
  assert.ok(keys({ keys: [{ kty: "RSA", kid: "test", n: "fixture", e: "AQAB" }] }));
  assert.equal(keys({ keys: [] }), false);
});

const classroomFile = "http/v1/classroom.openapi.json";
covered.add("backend/contracts/" + classroomFile);

test("CC-139 exposes only session-protected Classroom operations and validates reserved fields", () => {
  const spec = readJson(classroomFile);
  const operations = {};
  for (const [path, methods] of Object.entries(spec.paths)) {
    assert.ok(path.startsWith("/api/v1/"));
    for (const [method, operation] of Object.entries(methods)) {
      assert.deepEqual(operation.security, [{ userBearer: [] }]);
      operations[operation.operationId] = method.toUpperCase() + " " + path;
    }
  }
  assert.deepEqual(operations, contractCatalog.classroom.operations);
  const schema = spec.components.schemas;
  const join = ajv.compile(schema.JoinInput);
  const invite = ajv.compile(schema.InviteSummary);
  assert.ok(join({ code: "fixture-classroom-code" }));
  assert.equal(join({ code: "fixture-classroom-code", userId: "injected" }), false);
  const meta = { invitationId: "8ec8ca76-7873-4a18-a71b-0b6299f33ed1",
    expiresAt: "2027-01-01T12:00:00Z", revokedAt: null, state: "ACTIVE" };
  assert.ok(invite(meta));
  assert.equal(invite({ ...meta, code: "fixture-classroom-code" }), false);
});

function checkCoverage(files, contents = path => checkoutContents(resolve(root, path))) {
  const missing = files.filter(path => !covered.has(path) && contractFile(path, contents));
  assert.deepEqual(missing, [], "Unvalidated contract(s): " + missing.join(", "));
}

for (const file of ["http/v1/labs.openapi.json", "http/v1/lab-internal.openapi.json"])
  covered.add("backend/contracts/" + file);

test("CC-141 Lab contracts keep public configuration separate from internal test references", () => {
  const spec = readJson("http/v1/labs.openapi.json");
  assertLocalReferences(spec);
  for (const [path, methods] of Object.entries(spec.paths)) {
    assert.ok(path.startsWith("/api/v1/classes/"));
    for (const op of Object.values(methods)) assert.deepEqual(op.security, [{ userBearer: [] }]);
  }
  const input = ajv.compile({ $defs: fixtureSchema(spec.components.schemas), $ref: "#/$defs/LabInput" });
  const sample = { title: "Lab giả", opensAt: "2027-01-01T01:00:00Z", deadlineAt: "2027-01-01T02:00:00Z",
    timeZone: "Asia/Ho_Chi_Minh", maxScore: "10", audienceMembershipIds: ["fixture-member"],
    items: [{ problemVersionId: "fixture-version", mode: "SUBTASK", maxScore: "10", languages: ["C"],
      aiPolicy: { preset: "OFF", allowedFunctions: [], maxHintLevel: 0, reason: "Bài vận dụng" },
      weights: [{ groupKey: "basic", weight: "10" }] }] };
  assert.ok(input(sample), JSON.stringify(input.errors));
  assert.equal(input({ ...sample, userId: "injected" }), false);
  assert.equal(input({ ...sample, items: [{ ...sample.items[0], testRefs: ["hidden-test"] }] }), false);
  assert.equal(input({ ...sample, items: [{ ...sample.items[0], aiPolicy: {
    preset: "OFF", allowedFunctions: ["AI-04"], maxHintLevel: 0, reason: "Không hợp lệ" } }] }), false);
  const internal = readJson("http/v1/lab-internal.openapi.json");
  assertLocalReferences(internal);
  for (const [path, methods] of Object.entries(internal.paths)) {
    assert.ok(path.startsWith("/internal/v1/"));
    for (const [method, op] of Object.entries(methods)) {
      if (httpMethods.has(method)) assert.deepEqual(op.security, [{ workloadBearer: [] }]);
    }
  }
  assert.equal(spec.components.schemas.LabProblemMetadata, undefined);
  assert.equal(internal.components.schemas.LabProblemMetadata.properties.input, undefined);
  assert.equal(internal.components.schemas.LabProblemMetadata.properties.expectedOutput, undefined);
});

test("CC-142 registration scope does not substitute a workload for the submitting learner", () => {
  const doc = readJson("http/v1/auth-workload.openapi.json");
  const validate = ajv.compile(doc.paths["/internal/v1/token"].post.requestBody.content["application/x-www-form-urlencoded"].schema);
  assert.ok(validate({ grant_type: "client_credentials", scope: "grade-operation:register" }));
  assert.equal(validate({ grant_type: "client_credentials", scope: "submission:admission" }), false);
  assert.ok(validate({ grant_type: "urn:ietf:params:oauth:grant-type:token-exchange", scope: "lab:metadata:read",
    subject_token: "fixture", subject_token_type: "urn:ietf:params:oauth:token-type:access_token", audience: "problem-service" }));
});

test("Every contract in the checkout has a registered check", () => {
  const files = execFileSync("git", ["ls-files", "-z", "--cached", "--others", "--exclude-standard"],
    { cwd: root, encoding: "utf8" });
  checkCoverage(files.split("\0"));
});

test("Reject unregistered schemas and API documents outside the catalog", () => {
  for (const path of ["docs/design/cc124.schema.json", "docs/OpenAPI.yaml", "frontend/asyncapi.yml",
    "backend/auth-service/src/main/resources/events/new.json", "docs/schemas/example.json"]) {
    assert.throws(() => checkCoverage([path]), /Unvalidated contract/);
  }
  checkCoverage(["docs/design/frontend.md", "frontend/package.json", ...covered]);
});

for (const [file, source] of [
  ["grades.yaml", "openapi: 3.1.0\ninfo: {title: Grades}\n"],
  ["grades.yml", "# comment\n'asyncapi': 3.0.0"],
  ["grades.YAML", "title: grades\n---\n{$schema: example}"],
  ["grades.json", '\uFEFF{"openapi":"3.1.0"}'],
  ["events-list.json", '{"asyncapi":"3.0.0"}'],
  ["model.json", '{"$schema":"example"}'],
  ["legacy.yml", "swagger: '2.0'"],
]) {
  test("Select and reject unregistered root contract in " + file, () => {
    const path = "docs/design/" + file;
    const contents = () => [source];
    const { jobs } = plan([path], contents);
    assert.ok(jobs.includes("contracts"));
    assert.ok(jobs.includes("prototype"));
    assert.throws(() => checkCoverage([path], contents), /Unvalidated contract/);
  });
}

test("Ignore nested keys, strings, comments and non-map roots", () => {
  for (const [file, source] of [
    ["grades.yaml", "# openapi: 3.1.0\ninfo: {asyncapi: example}\ntext: 'openapi: 3'"],
    ["grades.yml", "- openapi: 3.1.0"],
    ["grades.json", '{"info":{"$schema":"example"},"openapiVersion":"3"}'],
    ["grades.json", "null"],
  ]) {
    const path = "docs/design/" + file;
    const contents = () => [source];
    assert.deepEqual(plan([path], contents).jobs, ["prototype"]);
    checkCoverage([path], contents);
  }
});

test("Malformed candidate files cannot silently pass coverage", () => {
  for (const path of ["docs/design/grades.yaml", "docs/design/grades.json"]) {
    const contents = () => ["{"];
    assert.throws(() => checkCoverage([path], contents), /Invalid (JSON|YAML)/);
    assert.ok(plan([path], contents).jobs.includes("contracts"));
    assert.ok(plan([path], () => ["{}", "{"]).jobs.includes("contracts"));
    checkCoverage([path], () => ["{}"]);
  }
});

// Replay the supported baseline through the current schemas as well.
function previous(file) {
  return JSON.parse(execFileSync("git", ["show", base + ":backend/contracts/" + file], { cwd: root, encoding: "utf8" }));
}

if (replay) {
  test("Keep supported operations, version and event fixtures", () => {
    const old = previous(catalog.file);
    for (const [path, item] of Object.entries(old.paths)) {
      for (const method of Object.keys(item).filter(key => httpMethods.has(key))) {
        assert.equal(publicContract.paths[path]?.[method]?.operationId, item[method].operationId);
        for (const status of Object.keys(item[method].responses))
          assert.ok(publicContract.paths[path][method].responses[status]);
      }
    }
    if (JSON.stringify(old) !== JSON.stringify(publicContract)) {
      const version = value => value.split(".").map(Number);
      const [major, minor, patch] = version(old.info.version);
      const [nextMajor, nextMinor, nextPatch] = version(publicContract.info.version);
      assert.ok(nextMajor === major && (nextMinor > minor || (nextMinor === minor && nextPatch > patch)));
    }
    for (const event of previous("fixtures/events-v1.json")) assert.ok(validateEvent(event));
  });
}
const validateEventShape = ajv.compile(eventSchema);

function validateEvent(event) {
  return validateEventShape(event) && (
    event.eventType !== "LabGradeSourceChanged" || event.aggregateRevision === event.payload.sourceSeq
  );
}

test("Danh mục D22 và fixture bao phủ đủ loại sự kiện v1", () => {
  const types = Object.keys(eventCatalog.events).sort();
  assert.deepEqual(eventSchema.oneOf.map(({ $ref }) => $ref.split("/").at(-1)).sort(), types);
  assert.deepEqual(eventFixtures.map(({ eventType }) => eventType).sort(), types);
  assert.equal(readJson("e07/manifest.example.json").contract.eventDesignSchemaFile, eventCatalog.file);
});

for (const fixture of eventFixtures) {
  test(`Sự kiện D22 ${fixture.eventType} đúng producer, phiên bản và payload`, () => {
    assert.equal(fixture.producer, eventCatalog.events[fixture.eventType].producer);
    assert.equal(fixture.schemaVersion, eventCatalog.schemaVersion);
    assert.ok(validateEvent(fixture), validateEventShape.errors
      ? ajv.errorsText(validateEventShape.errors)
      : "LabGradeSourceChanged: aggregateRevision phải bằng payload.sourceSeq");
    assert.equal(validateEvent({ ...fixture, schemaVersion: 2 }), false);
    const otherProducer = fixture.producer === "learning" ? "submission" : "learning";
    assert.equal(validateEvent({ ...fixture, producer: otherProducer }), false);
  });
}

test("Kết quả Lab cần định danh đối soát và verdict phải khớp solved", () => {
  const event = structuredClone(eventFixtures.find(({ eventType }) => eventType === "SubmissionResultEffective"));
  const { operationId, ...missingOperation } = event;
  assert.equal(validateEvent(missingOperation), false);
  event.payload.solved = true;
  assert.equal(validateEvent(event), false);
  event.payload.verdict = "AC";
  assert.ok(validateEvent(event), ajv.errorsText(validateEventShape.errors));
  event.payload.score = 9;
  assert.equal(validateEvent(event), false);
});

test("Mỗi phiên bản sự kiện trong manifest E07 ready là số nguyên dương", () => {
  const manifest = readJson("e07/manifest.example.json");
  const digest = "a".repeat(64);
  Object.assign(manifest, { status: "ready", commitSha: "a".repeat(40) });
  Object.assign(manifest.contract, {
    openapiFile: "http/v1/locked.openapi.json",
    openapiArtifactDigest: digest,
    eventSchemas: { JudgingRunRequested: 1, GradebookPublished: 1 },
  });
  Object.assign(manifest.fixture, {
    datasetDigest: digest,
    problemVersionId: "fixture-problem-v1",
    testSuiteVersionId: "fixture-tests-v1",
  });
  for (const section of [manifest.configuration, manifest.dependencyLocks]) {
    for (const file of Object.keys(section)) section[file] = digest;
  }
  for (const language of Object.keys(manifest.runtimeArtifacts)) {
    manifest.runtimeArtifacts[language] = "fixture-runtime-v1";
  }
  Object.assign(manifest.ai, {
    adapterRevision: "fixture-adapter-v1",
    modelVersion: "fixture-model-v1",
    promptVersion: "fixture-prompt-v1",
  });
  const validate = ajv.compile(readJson("e07/manifest.schema.json"));
  assert.ok(validate(manifest), ajv.errorsText(validate.errors));
  for (const invalid of [null, 0, "1"]) {
    manifest.contract.eventSchemas.JudgingRunRequested = invalid;
    assert.equal(validate(manifest), false);
    assert.ok(validate.errors.some(({ instancePath }) =>
      instancePath === "/contract/eventSchemas/JudgingRunRequested"));
  }
});

test("Revision đối soát của LabGradeSourceChanged phải bằng sourceSeq", () => {
  const event = structuredClone(eventFixtures.find(({ eventType }) => eventType === "LabGradeSourceChanged"));
  event.payload.sourceSeq = 1;
  assert.ok(validateEvent(event), "Cặp revision/sourceSeq 1/1 phải hợp lệ");
  event.payload.sourceSeq = 0;
  assert.equal(validateEvent(event), false, "Cặp revision/sourceSeq 1/0 phải bị từ chối");
});

test("CC-164 requires a pinned suite for historical reads and exposes metadata only", () => {
  const defs = readJson(internalFile).components.schemas;
  const request = ajv.compile(defs.ResolveMetadata);
  const response = ajv.compile(defs.SubmissionMetadata);
  const input = { problemVersionId: "version", language: "CPP", purpose: "PRACTICE" };
  assert.ok(request(input));
  assert.equal(request({ ...input, purpose: "LAB" }), false);
  assert.ok(request({ ...input, purpose: "REJUDGE", testSuiteVersionId: "suite" }));
  const result = { problemId: "problem", problemVersionId: "version", language: "CPP",
    testSuiteVersionId: "suite", comparatorVersionId: "cmp", gradingConfigId: "grading",
    timeLimitMs: 1000, memoryLimitMiB: 256, testCount: 2 };
  assert.ok(response(result));
  assert.ok(response({ ...result, testCaseIds: ["one", "two"] }));
  assert.equal(response({ ...result, testCaseIds: ["one", "one"] }), false);
  assert.equal(response({ ...result, cases: [] }), false);
});
