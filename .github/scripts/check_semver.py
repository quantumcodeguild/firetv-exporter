#!/usr/bin/env python3
"""Validate SemVer 2.0.0 compliance and monotonic version rules for FireTV Exporter."""

import argparse
import os
import re
import subprocess
import sys
from pathlib import Path

SEMVER_RE = re.compile(
    r"^(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)"
    r"(?:-((?:0|[1-9]\d*|\d*[a-zA-Z-][0-9a-zA-Z-]*)"
    r"(?:\.(?:0|[1-9]\d*|\d*[a-zA-Z-][0-9a-zA-Z-]*))*))?"
    r"(?:\+([0-9a-zA-Z-]+(?:\.[0-9a-zA-Z-]+)*))?$"
)

CONVENTIONAL_PR_RE = re.compile(
    r"^(feat|fix|docs|style|refactor|perf|test|build|ci|chore|revert)"
    r"(\([a-zA-Z0-9._/-]+\))?!?: .+"
)


def parse_semver(version: str):
    m = SEMVER_RE.match(version.strip())
    if not m:
        return None
    major, minor, patch = int(m.group(1)), int(m.group(2)), int(m.group(3))
    prerelease = m.group(4).split(".") if m.group(4) else []
    return (major, minor, patch, prerelease)


def compare_prerelease(a: list[str], b: list[str]) -> int:
    # No prerelease > any prerelease per SemVer 2.0.0 section 11.3
    if not a and not b:
        return 0
    if not a:
        return 1
    if not b:
        return -1
    for ia, ib in zip(a, b):
        if ia == ib:
            continue
        a_num = ia.isdigit()
        b_num = ib.isdigit()
        if a_num and b_num:
            return -1 if int(ia) < int(ib) else 1
        if a_num != b_num:
            return -1 if a_num else 1
        return -1 if ia < ib else 1
    if len(a) == len(b):
        return 0
    return -1 if len(a) < len(b) else 1


def compare_semver(v1: str, v2: str) -> int:
    p1 = parse_semver(v1)
    p2 = parse_semver(v2)
    if p1 is None or p2 is None:
        raise ValueError(f"Invalid SemVer comparison: {v1!r} vs {v2!r}")
    for x, y in zip(p1[:3], p2[:3]):
        if x != y:
            return -1 if x < y else 1
    return compare_prerelease(p1[3], p2[3])


def parse_gradle_properties(text: str) -> tuple[str, int]:
    props = {}
    for line in text.splitlines():
        line = line.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        k, v = line.split("=", 1)
        props[k.strip()] = v.strip()
    version = props.get("appVersion", "")
    code_raw = props.get("appVersionCode", "")
    if not parse_semver(version):
        raise SystemExit(f"ERROR: appVersion '{version}' in gradle.properties is not valid SemVer 2.0.0")
    if not re.fullmatch(r"[1-9]\d*", code_raw):
        raise SystemExit(f"ERROR: appVersionCode '{code_raw}' in gradle.properties must be a positive integer")
    return version, int(code_raw)


def git_show_file(ref: str, path: str) -> str | None:
    res = subprocess.run(
        ["git", "show", f"{ref}:{path}"],
        capture_output=True,
        text=True,
        check=False,
    )
    if res.returncode != 0:
        return None
    return res.stdout


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--mode", choices=["pr", "push"], required=True)
    parser.add_argument("--base-ref", default="")
    parser.add_argument("--pr-title", default="")
    parser.add_argument("--git-ref", default="")
    args = parser.parse_args()

    props_text = Path("gradle.properties").read_text(encoding="utf-8")
    curr_ver, curr_code = parse_gradle_properties(props_text)
    print(f"Current gradle.properties: appVersion={curr_ver}, appVersionCode={curr_code}")

    if args.mode == "pr":
        if args.pr_title and not CONVENTIONAL_PR_RE.match(args.pr_title.strip()):
            print(
                f"ERROR: PR title '{args.pr_title}' must follow Conventional Commits for SemVer "
                "(e.g. 'feat: ...', 'fix: ...', 'feat!: ...', 'ci: ...', 'docs: ...').",
                file=sys.stderr,
            )
            return 1

        if args.base_ref:
            base_text = git_show_file(f"origin/{args.base_ref}", "gradle.properties")
            if base_text:
                base_ver, base_code = parse_gradle_properties(base_text)
                cmp = compare_semver(curr_ver, base_ver)
                if cmp < 0:
                    print(
                        f"ERROR: appVersion downgraded from {base_ver} to {curr_ver}.",
                        file=sys.stderr,
                    )
                    return 1
                if cmp > 0 and curr_code <= base_code:
                    print(
                        f"ERROR: appVersion bumped ({base_ver} -> {curr_ver}) without incrementing "
                        f"appVersionCode ({base_code} -> {curr_code}).",
                        file=sys.stderr,
                    )
                    return 1
                if curr_code < base_code:
                    print(
                        f"ERROR: appVersionCode decreased ({base_code} -> {curr_code}).",
                        file=sys.stderr,
                    )
                    return 1
                print(f"PR version check passed against {args.base_ref} ({base_ver}/{base_code} -> {curr_ver}/{curr_code})")

    elif args.mode == "push":
        if args.git_ref.startswith("refs/tags/"):
            tag = args.git_ref.removeprefix("refs/tags/")
            if not tag.startswith("v"):
                print(f"ERROR: Release tag '{tag}' must start with 'v' (e.g. v1.0.0).", file=sys.stderr)
                return 1
            tag_ver = tag[1:]
            if not parse_semver(tag_ver):
                print(f"ERROR: Tag '{tag}' is not valid SemVer 2.0.0.", file=sys.stderr)
                return 1
            if tag_ver != curr_ver:
                print(
                    f"ERROR: Tag version '{tag_ver}' does not match gradle.properties appVersion '{curr_ver}'.",
                    file=sys.stderr,
                )
                return 1
            print(f"Tag SemVer check passed: {tag} == appVersion {curr_ver}")

        # Ensure appVersion is >= latest existing v* SemVer tag
        tags_res = subprocess.run(["git", "tag", "--list", "v*"], capture_output=True, text=True, check=False)
        semver_tags = []
        for t in tags_res.stdout.splitlines():
            t = t.strip()
            if t.startswith("v") and parse_semver(t[1:]):
                semver_tags.append(t[1:])
        for existing_ver in semver_tags:
            if compare_semver(curr_ver, existing_ver) < 0:
                print(
                    f"ERROR: appVersion '{curr_ver}' is lower than existing SemVer tag 'v{existing_ver}'.",
                    file=sys.stderr,
                )
                return 1

    return 0


if __name__ == "__main__":
    sys.exit(main())
