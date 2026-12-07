#!/usr/bin/env python3
"""Generate a deterministic CycloneDX 1.5 JSON SBOM for VeloCast release artifacts."""

from __future__ import annotations

import argparse
import hashlib
import json
from pathlib import Path


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as fh:
        for chunk in iter(lambda: fh.read(65536), b""):
            h.update(chunk)
    return h.hexdigest()


def to_purl(coord: str) -> str:
    parts = coord.split(":")
    if len(parts) != 3:
        return f"pkg:generic/{coord}"
    group, name, version = parts
    return f"pkg:maven/{group}/{name}@{version}"


def main() -> int:
    parser = argparse.ArgumentParser(description="Generate CycloneDX 1.5 SBOM for VeloCast.")
    parser.add_argument("--report", required=True, help="Path to dependency-license-report.json")
    parser.add_argument("--version", required=True, help="Release version string (e.g. 2.1.0)")
    parser.add_argument("--output", required=True, help="Output .cdx.json file path")
    parser.add_argument(
        "--artifact",
        action="append",
        default=[],
        help="Optional release artifact path to record in metadata/components",
    )
    args = parser.parse_args()

    report_path = Path(args.report)
    data = json.loads(report_path.read_text(encoding="utf-8"))

    components = []
    for artifact_str in sorted(args.artifact):
        art_path = Path(artifact_str)
        if not art_path.is_file():
            raise FileNotFoundError(f"Release artifact not found: {art_path}")
        components.append(
            {
                "type": "application" if art_path.suffix == ".apk" else "library",
                "name": art_path.name,
                "version": args.version,
                "hashes": [{"alg": "SHA-256", "content": sha256_file(art_path)}],
                "licenses": [{"license": {"id": "Apache-2.0"}}],
            }
        )

    for item in sorted(data.get("artifacts", []), key=lambda x: x["coordinate"]):
        coord = item["coordinate"]
        parts = coord.split(":")
        group = parts[0] if len(parts) >= 1 else ""
        name = parts[1] if len(parts) >= 2 else coord
        version = parts[2] if len(parts) >= 3 else "unknown"
        licenses = [{"license": {"name": lic}} for lic in item.get("licenses", [])]
        components.append(
            {
                "type": "library",
                "group": group,
                "name": name,
                "version": version,
                "purl": to_purl(coord),
                "licenses": licenses,
            }
        )

    sbom = {
        "bomFormat": "CycloneDX",
        "specVersion": "1.5",
        "version": 1,
        "metadata": {
            "component": {
                "type": "application",
                "name": "velocast",
                "version": args.version,
                "licenses": [{"license": {"id": "Apache-2.0"}}],
            }
        },
        "components": components,
    }

    out_path = Path(args.output)
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(json.dumps(sbom, indent=2) + "\n", encoding="utf-8")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
