import { createHash } from "node:crypto";
import { readFileSync, writeFileSync } from "node:fs";
import { execFileSync } from "node:child_process";
import { isDeepStrictEqual } from "node:util";
import Ajv from "ajv/dist/2020.js";
import formats from "ajv-formats";
import { services } from "./ci.mjs";

const read = file => JSON.parse(readFileSync(file, "utf8"));
const digest = file => "sha256:" + createHash("sha256").update(readFileSync(file)).digest("hex");
const root = "backend/contracts/";
const validate = formats(new Ajv({ strict: false })).compile(read(root + "e07/manifest.schema.json"));

export function collect() {
  const manifest = read(root + "e07/manifest.example.json");
  manifest.commitSha = execFileSync("git", ["rev-parse", "HEAD"], { encoding: "utf8" }).trim();
  const contract = manifest.contract;
  contract.openapiFile = contract.publicOpenapiFile;
  contract.openapiArtifactDigest = digest(root + contract.openapiFile);
  contract.eventSchemas = Object.fromEntries(read(root + "fixtures/events-v1.json")
    .map(event => [event.eventType, event.schemaVersion]));
  manifest.configuration["infrastructure/docker/platform/.env.example"] = null;
  for (const path of Object.keys(manifest.configuration)) manifest.configuration[path] = digest(path);
  const modules = services.flatMap(name => ["pom.xml", ".mvn/wrapper/maven-wrapper.properties"]
    .map(file => "backend/" + name + "/" + file));
  for (const path of [".github/tooling/package-lock.json", "frontend/package-lock.json",
    root + contract.eventDesignSchemaFile, ...modules]) manifest.dependencyLocks[path] = digest(path);
  if (!validate(manifest)) throw Error(JSON.stringify(validate.errors));
  return manifest;
}

export function compare(a, b) {
  const errors = [];
  if (!validate(a.manifest) || !validate(b.manifest) || a.manifest.status !== "ready" ||
      b.manifest.status !== "ready" || !isDeepStrictEqual(a.manifest, b.manifest))
    errors.push("Missing or different locked inputs");
  if (!a.environment || !b.environment || a.environment === b.environment)
    errors.push("Independent environments required");
  for (const id of ["T1", "T2", "T3", "T4", "T5", "T6"]) {
    const item = a.results?.[id];
    if (!item?.receipt || !Number.isFinite(item.score) || !item.verdict ||
        !isDeepStrictEqual(item, b.results?.[id])) errors.push(id);
  }
  for (const run of [a, b])
    if (run.ai?.rubric !== true || run.ai?.permissions !== true || run.ai?.variation !== true)
      errors.push("AI evidence missing or failed");
  return errors;
}

if (import.meta.main) {
  const [left, right] = process.argv.slice(2);
  if (!left) console.log(JSON.stringify(collect(), null, 2));
  else {
    const errors = compare(read(left), read(right));
    writeFileSync("diff-report.json", JSON.stringify({ errors }, null, 2));
    if (errors.length) process.exitCode = 1;
  }
}
