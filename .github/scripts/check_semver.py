#!/usr/bin/env python3
"""Validate SemVer 2.0.0 compliance, PR SemVer labels, and monotonic version rules."""

import argparse
import json
import os
import re
import subprocess
import sys
import urllib.error
import urllib.request
from pathlib import Path

SEMVER_RE = re.compile(
    r"^(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)"
    r"(?:-((?:0|[1-9]\d*|\d*[a-zA-Z-][0-9a-zA-Z-]*)"
    r"(?:\.(?:0|[1-9]\d*|\d*[a-zA-Z-][0-9a-zA-Z-]*))*))?"
    r"(?:\+([0-9a-zA-Z-]+(?:\.[0-9a-zA-Z-]+)*))?$"
)

CONVENTIONAL_PR_RE = re.compile(
    r"^(feat|fix|docs|style|refactor|perf|test|build|ci|chore|revert)"
    r"(\([a-zA-Z0-9._/-]+\))?!?: .+",
    re.IGNORECASE,
)

LABEL_ALIASES = {
    "semver:major": "major",
    "major": "major",
    "semver:minor": "minor",
    "minor": "minor",
    "semver:patch": "patch",
    "patch": "patch",
    "semver:prerelease": "prerelease",
    "prerelease": "prerelease",
    "semver:none": "none",
    "skip-semver": "none",
}


def parse_semver(version: str):
    m = SEMVER_RE.match(version.strip())
    if not m:
        return None
    major, minor, patch = int(m.group(1)), int(m.group(2)), int(m.group(3))
    prerelease = m.group(4).split(".") if m.group(4) else []
    return (major, minor, patch, prerelease)


def compare_prerelease(a: list[str], b: list[str]) -> int:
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


def fetch_live_pr_metadata(pr_number: str) -> tuple[str, str] | None:
    token = os.environ.get("GH_TOKEN", "").strip()
    repo = os.environ.get("GITHUB_REPOSITORY", "").strip()
    if not (token and repo and pr_number.strip()):
        return None
    url = f"https://api.github.com/repos/{repo}/pulls/{pr_number.strip()}"
    req = urllib.request.Request(
        url,
        headers={
            "Authorization": f"Bearer {token}",
            "Accept": "application/vnd.github+json",
            "User-Agent": "firetv-exporter-semver-check",
        },
    )
    try:
        with urllib.request.urlopen(req, timeout=10) as resp:
            data = json.loads(resp.read().decode("utf-8"))
        title = data.get("title", "")
        labels = ",".join(
            lbl.get("name", "") for lbl in data.get("labels", []) if isinstance(lbl, dict) and lbl.get("name")
        )
        return title, labels
    except (urllib.error.URLError, TimeoutError, json.JSONDecodeError) as exc:
        print(f"WARNING: Could not fetch live PR metadata ({exc}); falling back to event payload.")
        return None


def resolve_pr_semver_label(raw_labels: str) -> str:
    found = set()
    for lbl in re.split(r"[\n,]+", raw_labels):
        normalized = lbl.strip().lower()
        if normalized in LABEL_ALIASES:
            found.add(LABEL_ALIASES[normalized])
    if len(found) == 0:
        raise SystemExit(
            "ERROR: PR must have exactly one SemVer label: "
            "semver:major, semver:minor, semver:patch, semver:prerelease, or semver:none"
        )
    if len(found) > 1:
        raise SystemExit(f"ERROR: PR has conflicting SemVer labels: {sorted(found)}")
    return next(iter(found))


def validate_pr_bump(bump: str, base_ver: str, base_code: int, curr_ver: str, curr_code: int):
    bp = parse_semver(base_ver)
    cp = parse_semver(curr_ver)
    assert bp is not None and cp is not None

    if bump == "none":
        if curr_ver != base_ver or curr_code != base_code:
            raise SystemExit(
                f"ERROR: Label is 'semver:none', so appVersion ({base_ver} -> {curr_ver}) and "
                f"appVersionCode ({base_code} -> {curr_code}) must remain unchanged."
            )
        return

    if curr_code <= base_code:
        raise SystemExit(
            f"ERROR: Label 'semver:{bump}' requires incrementing appVersionCode "
            f"(base={base_code}, current={curr_code})."
        )

    base_major, base_minor, base_patch, _ = bp
    if bump == "major":
        expected = f"{base_major + 1}.0.0"
        if curr_ver != expected:
            raise SystemExit(f"ERROR: Label 'semver:major' requires appVersion={expected}, found '{curr_ver}'.")
    elif bump == "minor":
        expected = f"{base_major}.{base_minor + 1}.0"
        if curr_ver != expected:
            raise SystemExit(f"ERROR: Label 'semver:minor' requires appVersion={expected}, found '{curr_ver}'.")
    elif bump == "patch":
        expected = f"{base_major}.{base_minor}.{base_patch + 1}"
        if curr_ver != expected:
            raise SystemExit(f"ERROR: Label 'semver:patch' requires appVersion={expected}, found '{curr_ver}'.")
    elif bump == "prerelease":
        if not cp[3]:
            raise SystemExit(f"ERROR: Label 'semver:prerelease' requires a prerelease suffix (e.g. 1.0.1-rc.1), found '{curr_ver}'.")
        if compare_semver(curr_ver, base_ver) <= 0:
            raise SystemExit(f"ERROR: Prerelease '{curr_ver}' must be strictly greater than base '{base_ver}'.")


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--mode", choices=["pr", "push"], required=True)
    parser.add_argument("--base-ref", default="")
    parser.add_argument("--pr-title", default="")
    parser.add_argument("--pr-labels", default="")
    parser.add_argument("--pr-number", default="")
    parser.add_argument("--git-ref", default="")
    args = parser.parse_args()

    props_text = Path("gradle.properties").read_text(encoding="utf-8")
    curr_ver, curr_code = parse_gradle_properties(props_text)
    print(f"Current gradle.properties: appVersion={curr_ver}, appVersionCode={curr_code}")

    if args.mode == "pr":
        pr_title = args.pr_title
        pr_labels = args.pr_labels
        live = fetch_live_pr_metadata(args.pr_number)
        if live is not None:
            pr_title, pr_labels = live
            print(f"Fetched live PR #{args.pr_number.strip()} metadata from GitHub API.")

        print(f"Evaluating PR title: {pr_title!r}")
        print(f"Evaluating PR labels: {pr_labels!r}")

        if not CONVENTIONAL_PR_RE.match(pr_title.strip()):
            print(
                f"ERROR: PR title '{pr_title}' must follow Conventional Commits for SemVer "
                "(e.g. 'feat: ...', 'fix: ...', 'feat!: ...', 'ci: ...', 'docs: ...').",
                file=sys.stderr,
            )
            return 1

        bump = resolve_pr_semver_label(pr_labels)

        if args.base_ref:
            base_text = git_show_file(f"origin/{args.base_ref}", "gradle.properties")
            if base_text:
                base_ver, base_code = parse_gradle_properties(base_text)
                validate_pr_bump(bump, base_ver, base_code, curr_ver, curr_code)
                print(
                    f"PR SemVer check passed ({bump}): {base_ver}/{base_code} -> {curr_ver}/{curr_code}"
                )
        else:
            print(f"PR SemVer label check passed ({bump})")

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

        tags_res = subprocess.run(["git", "tag", "--list", "v*"], capture_output=True, text=True, check=False)
        for t in tags_res.stdout.splitlines():
            t = t.strip()
            if t.startswith("v") and parse_semver(t[1:]):
                existing_ver = t[1:]
                if compare_semver(curr_ver, existing_ver) < 0:
                    print(
                        f"ERROR: appVersion '{curr_ver}' is lower than existing SemVer tag 'v{existing_ver}'.",
                        file=sys.stderr,
                    )
                    return 1

    return 0


if __name__ == "__main__":
    sys.exit(main())
