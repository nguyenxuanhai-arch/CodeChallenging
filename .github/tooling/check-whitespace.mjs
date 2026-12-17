import { spawnSync } from "node:child_process";

function git(args, options = {}) {
  const result = spawnSync("git", args, { encoding: "utf8", ...options });
  if (result.error) throw result.error;
  if (result.status !== 0) throw new Error(result.stderr || "git " + args.join(" ") + " failed");
  return result.stdout.trim();
}

try {
  const event = process.env.CHECK_EVENT || "";
  const suppliedBase = process.env.BASE_SHA || "";
  let base;
  if (suppliedBase && !/^0+$/.test(suppliedBase)) {
    git(["cat-file", "-e", suppliedBase + "^{commit}"]);
    base = event === "pull_request"
      ? git(["merge-base", suppliedBase, "HEAD"])
      : suppliedBase;
  } else {
    // A new branch has no 'before' SHA. Compare its complete net changes
    // with the shared integration/release baseline, not just its last commit.
    const currentBranch = process.env.CHECK_BRANCH || git(["branch", "--show-current"]);
    for (const branch of ["develop", "main"]) {
      if (branch === currentBranch) continue;
      const ref = "refs/remotes/origin/" + branch;
      const exists = spawnSync("git", ["show-ref", "--verify", "--quiet", ref]);
      if (exists.status === 1) continue;
      if (exists.error || exists.status !== 0) throw new Error("Cannot inspect " + ref);
      base = git(["merge-base", ref, "HEAD"]);
      break;
    }
    // No integration/release ref exists in a newly initialized repository.
    if (!base) base = git(["hash-object", "-t", "tree", "--stdin"], { input: "" });
  }
  console.log("Checking whitespace: " + base + "..HEAD");
  const result = spawnSync("git", ["diff", "--check", base, "HEAD"], { stdio: "inherit" });
  if (result.error) throw result.error;
  process.exitCode = result.status ?? 1;
} catch (error) {
  console.error(error.message);
  process.exitCode = 1;
}
