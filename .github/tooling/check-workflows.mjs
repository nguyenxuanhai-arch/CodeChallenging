import { readFileSync, readdirSync } from "node:fs";
import { fileURLToPath } from "node:url";
import path from "node:path";
import { parseDocument } from "yaml";

const directory = fileURLToPath(new URL("../workflows/", import.meta.url));
const files = process.argv.length > 2
  ? process.argv.slice(2).map((file) => path.resolve(file))
  : readdirSync(directory).filter((file) => /\.ya?ml$/.test(file)).map((file) => path.join(directory, file));

if (files.length === 0) {
  console.error("No workflow YAML files found.");
  process.exitCode = 1;
}

for (const file of files) {
  try {
    const document = parseDocument(readFileSync(file, "utf8"), { uniqueKeys: true, version: "1.2" });
    if (document.errors.length > 0) {
      for (const error of document.errors) console.error(file + ": " + error.message);
      process.exitCode = 1;
    } else {
      console.log("YAML syntax OK: " + path.basename(file));
    }
  } catch (error) {
    console.error(file + ": " + error.message);
    process.exitCode = 1;
  }
}
