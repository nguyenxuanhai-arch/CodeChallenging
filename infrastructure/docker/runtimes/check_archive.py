"""Validate a local docker save archive against the reviewed CC-76 OCI indexes."""
import argparse
import hashlib
import json
from pathlib import Path
import tarfile

from verify import LOCK


def check(path):
    expected = set(json.loads(LOCK.read_bytes())["runtimeArtifacts"].values())
    checked = set()
    with tarfile.open(path, "r:") as archive:
        index = json.load(archive.extractfile("index.json"))
        pending = list(index["manifests"])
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


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("archive", type=Path)
    check(parser.parse_args().archive)
