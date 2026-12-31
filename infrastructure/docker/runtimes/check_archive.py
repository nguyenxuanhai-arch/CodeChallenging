"""Validate a local docker save archive against the reviewed CC-76 OCI indexes."""
import argparse
import hashlib
import json
from pathlib import Path
import tarfile
import subprocess

from verify import LOCK, PROFILES, inspect_profiles


def check(path):
    artifacts = json.loads(LOCK.read_bytes())["runtimeArtifacts"]
    tags = {"cc-runtime-" + p["target"] + ":1": artifacts[lang] for lang, p in PROFILES.items()}
    expected = set(artifacts.values())
    checked = set()
    with tarfile.open(path, "r:") as archive:
        index = json.load(archive.extractfile("index.json"))
        pending = list(index["manifests"])
        names = {item["annotations"]["io.containerd.image.name"].removeprefix("docker.io/library/"):
                 item["digest"] for item in pending}
        if names != tags or len(pending) != len(tags):
            raise ValueError("Unexpected image names or digests")
        if {entry["digest"] for entry in pending} != expected:
            raise ValueError("Unexpected image indexes")
        while pending:
            entry = pending.pop()
            digest = entry["digest"]
            if digest in checked:
                continue
            if not digest.startswith("sha256:"):
                raise ValueError("Unsupported digest")
            member = archive.getmember("blobs/sha256/" + digest[7:])
            if not member.isfile() or member.size != entry["size"]:
                raise ValueError("Invalid blob size or type")
            with archive.extractfile(member) as blob:
                if "sha256:" + hashlib.file_digest(blob, "sha256").hexdigest() != digest:
                    raise ValueError("Corrupt blob " + digest)
            kind = entry["mediaType"]
            if kind.endswith("index.v1+json"):
                pending.extend(json.load(archive.extractfile(member))["manifests"])
            elif kind.endswith("manifest.v1+json"):
                manifest = json.load(archive.extractfile(member))
                pending.append(manifest["config"])
                pending.extend(manifest["layers"])
            checked.add(digest)
    print(len(expected), "indexes,", len(checked), "verified blobs")
    return tags


def restore(path, checksum):
    with path.open("rb") as stream:
        if hashlib.file_digest(stream, "sha256").hexdigest() != checksum.lower():
            raise ValueError("Archive checksum mismatch")
    tags = check(path)
    for tag, digest in tags.items():
        existing = subprocess.check_output(
            ["docker", "image", "ls", "--no-trunc", "-q", tag], text=True).strip()
        if existing and existing != digest:
            raise ValueError("Refusing to replace a different image: " + tag)
    subprocess.run(["docker", "image", "load", "-i", str(path)], check=True)
    if inspect_profiles() != json.loads(LOCK.read_bytes()):
        raise ValueError("Restored toolchain differs from lock")
    print("Restored and verified four runtime profiles")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("archive", type=Path)
    parser.add_argument("--restore-sha256", help="Load only after matching the trusted archive checksum")
    args = parser.parse_args()
    if args.restore_sha256 is None:
        check(args.archive)
    else:
        restore(args.archive, args.restore_sha256)
