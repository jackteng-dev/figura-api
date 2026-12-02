#!/usr/bin/env python3
"""Commerce V3 P11 §11.7: scan git-tracked files for committed secrets.

Prints file:line and the rule name only (never the matched value). Exit 1 when anything is found.
Usage: python3 scripts/security/scan-secrets.py [repo_root]
Works for any of the Figura repos (API / Web / App).
"""
import re
import subprocess
import sys
from pathlib import Path

RULES = [
    ("private-key", re.compile(r"-----BEGIN (?:RSA |EC |DSA |OPENSSH |PGP )?PRIVATE KEY-----")),
    ("aws-access-key", re.compile(r"\bAKIA[0-9A-Z]{16}\b")),
    ("google-api-key", re.compile(r"\bAIza[0-9A-Za-z_\-]{35}\b")),
    ("github-token", re.compile(r"\bgh[pousr]_[0-9A-Za-z]{36,}\b")),
    ("slack-token", re.compile(r"\bxox[abprs]-[0-9A-Za-z-]{10,}\b")),
    ("stripe-live-key", re.compile(r"\b(?:sk|rk)_live_[0-9A-Za-z]{16,}\b")),
    ("jwt", re.compile(r"\beyJ[A-Za-z0-9_-]{10,}\.eyJ[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]{10,}\b")),
    # Quoted literal assigned to a secret-like name (any file type).
    ("assigned-secret", re.compile(
        r"""(?ix)\b(password|passwd|secret|api[_-]?key|access[_-]?key|private[_-]?key|client[_-]?secret|token)\b
            ["']?\s*[:=]\s*(?P<q>["'])(?P<value>[^"'\s]{8,})(?P=q)""")),
]
# Values that are clearly not secrets.
PLACEHOLDER = re.compile(r"(?i)^(\$\{|<|\{\{|%|os\.environ|process\.env|System\.getenv|env\(|example|changeme|placeholder|dummy|xxxxx|\*{3,}|none|null|true|false|test[-_]|fake|sample|redacted)")
# Test fixtures and synthetic values that are allowed to look like secrets.
ALLOW_PATH = re.compile(r"(^|/)(src/test/|test/|tests/|test_support/|docs/|.*\.md$|.*\.lock$|package-lock\.json$|pubspec\.lock$)")
SKIP_EXT = {".png", ".jpg", ".jpeg", ".gif", ".webp", ".ico", ".glb", ".ttf", ".otf", ".woff", ".woff2", ".eot", ".jar", ".zip", ".pdf", ".svg"}
ALLOW_MARKER = "secret-scan: allow"
CONFIG_EXT = {".yml", ".yaml", ".properties", ".env", ".ini", ".toml", ".conf", ".cfg"}
# Unquoted key=value in config files.
CONFIG_RULE = re.compile(r"(?i)^\s*[\w.\-]*(password|passwd|secret|api[_-]?key|access[_-]?key|private[_-]?key|client[_-]?secret|token)[\w.\-]*\s*[:=]\s*(?P<value>[^\s#\"']{8,})\s*(#.*)?$")
# Property names (a.b.c), URL/query templates, and obviously synthetic test values.
# Structural exclusions only; a Base64 secret may legitimately contain '=', '+' or '/'.
#  - dotted property names (shop.push.web.public-key)
#  - string concatenation fragments ("+secret+")
#  - URL / query templates (://, ?a=, &a=)
#  - obviously synthetic values used by smoke scripts
NOT_SECRET = re.compile(r"(?i)^[a-z0-9_]+(\.[a-z0-9_\-]+)+$|^\+|\+$|://|[?&][a-z_][a-z0-9_]*=|^(wrong|invalid|local)[-_]|[-_](test|wrong)[-_]|^test[-_]")
KEY_BODY = re.compile(r"^[A-Za-z0-9+/=]{40,}$")
VENDOR = re.compile(r"(^|/)(src/assets/|node_modules/|vendor/|build/)")


def tracked(root: Path):
    out = subprocess.run(["git", "-C", str(root), "ls-files", "-z"], capture_output=True, check=True).stdout
    return [p for p in out.decode("utf-8", "replace").split("\0") if p]


def main() -> int:
    root = Path(sys.argv[1] if len(sys.argv) > 1 else ".").resolve()
    findings = 0
    for rel in tracked(root):
        path = root / rel
        if path.suffix.lower() in SKIP_EXT or not path.is_file():
            continue
        try:
            text = path.read_text(encoding="utf-8")
        except (UnicodeDecodeError, OSError):
            continue
        if VENDOR.search(rel):
            continue
        relaxed = bool(ALLOW_PATH.search(rel))
        config = path.suffix.lower() in CONFIG_EXT or path.name.startswith(".env")
        lines = text.splitlines()
        for number, line in enumerate(lines, 1):
            if ALLOW_MARKER in line or len(line) > 4000:
                continue
            hit = None
            if config and not relaxed:
                m = CONFIG_RULE.search(line)
                if m and not PLACEHOLDER.search(m.group("value")):
                    hit = "config-secret"
            for name, rule in ([] if hit else RULES):
                m = rule.search(line)
                if not m:
                    continue
                if name == "private-key":
                    following = lines[number].strip() if number < len(lines) else ""
                    if not KEY_BODY.match(following):
                        continue
                if name == "assigned-secret":
                    value = m.group("value")
                    if relaxed or PLACEHOLDER.search(value) or NOT_SECRET.search(value):
                        continue
                elif relaxed and name == "jwt":
                    continue
                hit = name
                break
            if hit:
                print(f"{rel}:{number}: {hit}")
                findings += 1
    print(f"secret scan: {findings} finding(s) in {root.name}", file=sys.stderr)
    return 1 if findings else 0


if __name__ == "__main__":
    sys.exit(main())
