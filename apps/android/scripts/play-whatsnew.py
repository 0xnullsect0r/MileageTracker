#!/usr/bin/env python3
"""Google Play "What's new" text for an Android release tag (PLAN §9, copied from Blindspot).

    apps/android/scripts/play-whatsnew.py android-v1.2.3 [OUT_DIR]

Writes OUT_DIR/whatsnew-en-US (default distribution/whatsnew). The text is the fastlane changelog
for the tag's versionCode (major*10000+minor*100+patch), apps/android/fastlane/metadata/android/
en-US/changelogs/<versionCode>.txt, when it exists. Otherwise it is the subjects of the commits
since the previous plain android-vX.Y.Z tag that touched apps/android, newest first, one "• "
line each. Either way it is cut to Play's 500-character limit on a line boundary. Needs the tags
in the clone (fetch-depth 0) for the commit fallback. Run from anywhere in the repo.
"""
import os
import re
import subprocess
import sys

LIMIT = 500
FALLBACK = "Bug fixes and improvements."
PLAIN = re.compile(r"^android-v(\d+)\.(\d+)\.(\d+)$")
VERSION = re.compile(r"^android-v(\d+)\.(\d+)\.(\d+)")
HERE = os.path.dirname(os.path.abspath(__file__))
CHANGELOGS = os.path.join(HERE, "..", "fastlane", "metadata", "android", "en-US", "changelogs")


def git(*args: str) -> str:
    return subprocess.run(["git", *args], check=True, capture_output=True, text=True).stdout


def version_code(tag: str) -> int | None:
    m = VERSION.match(tag)
    return int(m[1]) * 10000 + int(m[2]) * 100 + int(m[3]) if m else None


def changelog(tag: str) -> str | None:
    code = version_code(tag)
    path = os.path.join(CHANGELOGS, f"{code}.txt")
    if code is None or not os.path.exists(path):
        return None
    with open(path, encoding="utf-8") as f:
        return f.read().strip() or None


def previous_tag(tag: str) -> str | None:
    """Newest plain android-vX.Y.Z tag that is an ancestor of `tag` and isn't `tag` itself."""
    for t in git("tag", "--list", "android-v*", "--sort=-v:refname").split():
        if t == tag or not PLAIN.match(t):
            continue
        if subprocess.run(["git", "merge-base", "--is-ancestor", t, tag], capture_output=True).returncode == 0:
            return t
    return None


def subjects(rng: str, *paths: str) -> list[str]:
    out = git("log", "--no-merges", "--format=%s", rng, *(["--", *paths] if paths else []))
    seen, lines = set(), []
    for s in out.splitlines():
        s = s.strip()
        if s and s not in seen and not s.lower().startswith(("merge ", "wip")):
            seen.add(s)
            lines.append(f"• {s}")
    return lines


def compose(lines: list[str]) -> str:
    text = ""
    for line in lines:
        candidate = f"{text}\n{line}" if text else line
        if len(candidate) > LIMIT:
            if not text:  # a single long line: cut it
                text = line[: LIMIT - 1].rstrip() + "…"
            break
        text = candidate
    return text or FALLBACK


def main() -> None:
    tag = sys.argv[1]
    out_dir = sys.argv[2] if len(sys.argv) > 2 else "distribution/whatsnew"
    notes = changelog(tag)
    if notes is not None:
        source = f"changelogs/{version_code(tag)}.txt"
        lines = notes.splitlines()
    else:
        prev = previous_tag(tag)
        source = f"commits since {prev or 'the start'}"
        rng = f"{prev}..{tag}" if prev else tag
        lines = subjects(rng, "apps/android") or subjects(rng)
        if not prev:
            lines = lines[:10]
    text = compose(lines)
    assert len(text) <= LIMIT
    os.makedirs(out_dir, exist_ok=True)
    with open(os.path.join(out_dir, "whatsnew-en-US"), "w", encoding="utf-8") as f:
        f.write(text)  # no trailing newline: Play counts every character
    print(f"What's new for {tag} ({source}), {len(text)} chars:\n{text}")


if __name__ == "__main__":
    main()
