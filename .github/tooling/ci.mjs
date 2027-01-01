import { execFileSync } from "node:child_process";
import { appendFileSync, lstatSync, readFileSync } from "node:fs";
import { createRequire } from "node:module";

export const services = ["api-gateway", "auth-service", "user-service", "problem-service",
  "submission-service", "judging-service", "discovery-server", "learning-service"];
export const groups = ["backend", "frontend", "contracts", "migration", "infrastructure", "prototype"];
const identity = services.slice(0, 3);
const grading = services.slice(3, 6);

const require = createRequire(import.meta.url);
const markers = ["openapi", "asyncapi", "$schema", "swagger"];

export function checkoutContents(path) {
  if (!lstatSync(path).isFile()) throw Error("Expected a regular file: " + path);
  return [readFileSync(path, "utf8")];
}

export function contractFile(path, contents = checkoutContents) {
  if (!/\.(json|ya?ml)$/i.test(path)) return false;
  if (/(^|\/)(contracts?|events?|schemas?)\/|openapi|asyncapi|\.schema\.|(^|\/)schema\./i.test(path))
    return true;
  return contents(path).some(source => {
    if (/\.json$/i.test(path)) {
      let root;
      try {
        root = JSON.parse(source.replace(/^\uFEFF/, ""));
      } catch {
        throw new SyntaxError("Invalid JSON: " + path);
      }
      return root !== null && markers.some(key => Object.hasOwn(root, key));
    }
    // ci-summary also imports this module but does not install tooling dependencies.
    const { parseAllDocuments, isMap } = require("yaml");
    const docs = parseAllDocuments(source);
    if (docs.some(doc => doc.errors.length)) throw new SyntaxError("Invalid YAML: " + path);
    return docs.some(doc => isMap(doc.contents) && markers.some(key => doc.has(key)));
  });
}

export function plan(files, contents = checkoutContents) {
  const jobs = new Set(), modules = new Set(), reasons = new Set();
  function select(reason, ...names) {
    reasons.add(reason);
    for (const name of names) jobs.add(name);
  }
  function backend(names) {
    jobs.add("backend");
    for (const name of names) modules.add(name);
  }
  function full(reason) {
    select(reason, ...groups);
    backend(services);
  }
  if (!files?.length) full("No reliable range");
  for (const path of files ?? []) {
    if (/\.md$/i.test(path) && !/openapi|asyncapi|\.schema\.|\/events?\//i.test(path)) {
      reasons.add("Documentation");
      continue;
    }
    let contract;
    try {
      contract = contractFile(path, contents);
    } catch (error) {
      // An invalid base must not block repairs. Coverage validates the current checkout.
      if (!(error instanceof SyntaxError)) throw error;
      contract = true;
    }
    if (contract || /^backend\/contracts\/|openapi|asyncapi|\.schema\.|\/events?\//i.test(path)) {
      select("Shared contract", "contracts", "frontend");
      backend(services);
      if (path.startsWith("backend/contracts/")) continue;
    }
    const [, service] = path.split("/");
    if (/^(ai|backend\/ai-tutor-service)\//i.test(path))
      throw Error("AI module requires a mapped mock test runner before integration");
    if (/^backend\/[^/]+\/.*\/db\/migration\//.test(path) && !["auth-service", "user-service", "problem-service", "submission-service", "judging-service", "learning-service"].includes(service))
      throw Error("Missing database upgrade fixture for " + service);
    if (path.startsWith("backend/") && services.includes(service)) {
      backend(identity.includes(service) ? identity : grading.includes(service) ? grading : services);
      select(service, "contracts");
      if (/\/(controller|api|routes?)\/|Controller\.java$|Routes\.java$/i.test(path))
        select("HTTP consumer", "frontend");
      if (/migration|\.sql$/i.test(path)) select("Database", "migration");
      if (/Dockerfile|application.*\.(properties|ya?ml)/i.test(path))
        select("Service configuration", "infrastructure");
    } else if (path.startsWith("frontend/")) {
      select("Client and HTTP fixtures", "frontend", "contracts");
    } else if (path.startsWith("infrastructure/")) {
      select("Runtime dependencies", "infrastructure", "migration", "contracts");
      backend(services);
    } else if (/^docs\/(design|requirements)\//.test(path)) {
      select("Executable docs", "prototype");
    } else full("Shared or unclassified change");
  }
  return { jobs: [...jobs], modules: [...modules], reasons: [...reasons] };
}

const git = (...args) => execFileSync("git", args, { encoding: "utf8" }).trimEnd();
export function detect(event, before, head) {
  let base = "";
  const versions = new Map();
  if (event !== "workflow_dispatch" && [before, head].every(x => /^[a-f0-9]{40}$/.test(x))) {
    try {
      base = event === "pull_request" ? git("merge-base", before, head) : git("rev-parse", "--verify", before + "^{commit}");
      // --no-renames reports both endpoints as delete + add, even across modules.
      const entries = git("diff", "--name-status", "-z", "--no-renames", base, head, "--").split("\0");
      for (let i = 0; i < entries.length - 1; i += 2) {
        const status = entries[i];
        versions.set(entries[i + 1], status === "A" ? [head] : status === "D" ? [base] : [head, base]);
      }
    } catch {
      base = "";
      versions.clear();
    }
  }
  const contents = path => versions.get(path).map(ref =>
    execFileSync("git", ["cat-file", "blob", ref + ":" + path], { encoding: "utf8", maxBuffer: 16 * 1024 * 1024 }));
  return { base, head, ...plan([...versions.keys()], contents) };
}

export function summary(expected, needs) {
  if (!Array.isArray(expected) || new Set(expected).size !== expected.length ||
      expected.some(job => !groups.includes(job))) throw Error("Invalid job list");
  return ["detect-changes", "repository-quality", ...groups].map(job => {
    const required = !groups.includes(job) || expected.includes(job);
    const actual = needs[job]?.result ?? "missing";
    return { job, required, actual, ok: required ? actual === "success" : actual === "skipped" };
  });
}

export function verifyModules(expected, sha, read) {
  if (!expected.length || new Set(expected).size !== expected.length)
    throw Error("Invalid backend plan");
  for (const name of expected) {
    if (!services.includes(name)) throw Error("Unknown module");
    const report = read(name);
    if (report?.module !== name || report.sha !== sha || !Number.isInteger(report.tests) ||
        report.tests < 1 || report.failures !== 0 || report.errors !== 0 || report.skipped !== 0)
      throw Error("Missing or invalid test evidence: " + name);
  }
}

if (import.meta.main) {
  const env = process.env;
  const log = line => {
    console.log(line);
    appendFileSync(env.GITHUB_STEP_SUMMARY, line + "\n");
  };
  if (process.argv[2] === "detect") {
    const result = detect(env.GITHUB_EVENT_NAME, env.BEFORE, env.HEAD_SHA);
    log(JSON.stringify(result));
    for (const [key, value] of Object.entries(result))
      appendFileSync(env.GITHUB_OUTPUT, key + "=" + JSON.stringify(value) + "\n");
    appendFileSync(env.GITHUB_OUTPUT, "base_sha=" + result.base + "\n");
  } else {
    const rows = summary(JSON.parse(env.EXPECTED), JSON.parse(env.NEEDS));
    log("Job | Expected | Actual | Result\n---|---|---|---");
    for (const row of rows)
      log([row.job, row.required ? "required" : "N/A", row.actual, row.ok ? "OK" : "FAIL"].join(" | "));
    if (rows.some(row => !row.ok)) process.exitCode = 1;
    if (JSON.parse(env.EXPECTED).includes("backend")) {
      verifyModules(JSON.parse(env.MODULES), env.GITHUB_SHA, name => {
        const report = JSON.parse(readFileSync("reports/" + name + ".json", "utf8"));
        log(name + ": " + report.tests + " tests");
        return report;
      });
    }
  }
}
