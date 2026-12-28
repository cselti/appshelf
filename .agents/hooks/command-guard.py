#!/usr/bin/env python3
"""Cross-agent PreToolUse command guard for Antigravity and Claude Code.

Blocks:
- recursive + force `rm` (e.g. `rm -rf`, `rm -fr`, `rm -r -f`, `rm --recursive --force`)
- `git push`
- pull request creation (`gh pr create`, `gh api` creating a PR)
- direct HTTP calls (`curl`, `wget`, `http`, `httpie`) to github.com / api.github.com

Auto-detects caller payload schema:
- Antigravity: {"toolCall": {"args": {"CommandLine": "..."}}}
- Claude Code: {"tool_input": {"command": "..."}}
"""

from __future__ import annotations

import json
import os
import re
import shlex
import sys
from typing import Iterable, List, Optional, Tuple


WRAPPERS = {"sudo", "env", "command", "nohup", "timeout", "exec", "time", "builtin"}
HTTP_CLIENTS = {"curl", "wget", "http", "https", "httpie"}
GITHUB_HOST_RE = re.compile(r"(?:^|://|[./@])(?:api\.)?github\.com(?::\d+)?(?:/|$|\b)", re.IGNORECASE)
ENV_ASSIGN_RE = re.compile(r"^[A-Za-z_][A-Za-z0-9_]*=.*$")

# Git global flags that take a separate value token before the subcommand.
GIT_VALUE_FLAGS = {"-C", "-c", "--git-dir", "--work-tree", "--namespace", "--super-prefix", "--config-env"}

# `timeout` accepts an optional duration plus flags before the wrapped command.
TIMEOUT_VALUE_FLAGS = {"-s", "--signal", "-k", "--kill-after"}


def split_segments(cmd: str) -> List[str]:
    """Split a shell command string into simple segments, ignoring quoted separators."""
    segments: List[str] = []
    buf: List[str] = []
    quote: Optional[str] = None
    escaped = False
    i = 0
    n = len(cmd)

    while i < n:
        ch = cmd[i]
        if escaped:
            buf.append(ch)
            escaped = False
            i += 1
            continue
        if quote == "'":
            buf.append(ch)
            if ch == "'":
                quote = None
            i += 1
            continue
        if ch == "\\":
            buf.append(ch)
            escaped = True
            i += 1
            continue
        if quote == '"':
            buf.append(ch)
            if ch == '"':
                quote = None
            i += 1
            continue
        if ch in ("'", '"'):
            quote = ch
            buf.append(ch)
            i += 1
            continue
        # Command separators outside quotes
        if ch in (";", "\n"):
            seg = "".join(buf).strip()
            if seg:
                segments.append(seg)
            buf = []
            i += 1
            continue
        if ch in ("&", "|"):
            seg = "".join(buf).strip()
            if seg:
                segments.append(seg)
            buf = []
            if i + 1 < n and cmd[i + 1] == ch:
                i += 2
            else:
                i += 1
            continue
        buf.append(ch)
        i += 1

    seg = "".join(buf).strip()
    if seg:
        segments.append(seg)
    return segments


def tokenize(segment: str) -> List[str]:
    try:
        return shlex.split(segment, posix=True)
    except ValueError:
        return segment.split()


def strip_wrappers(tokens: List[str]) -> List[str]:
    """Remove leading env assignments and wrapper commands to expose the real binary."""
    idx = 0
    n = len(tokens)
    while idx < n:
        tok = tokens[idx]
        if ENV_ASSIGN_RE.match(tok):
            idx += 1
            continue
        base = os.path.basename(tok)
        if base in WRAPPERS:
            idx += 1
            if base == "timeout":
                while idx < n and tokens[idx].startswith("-"):
                    if tokens[idx] in TIMEOUT_VALUE_FLAGS:
                        idx += 2
                    else:
                        idx += 1
                if idx < n and not tokens[idx].startswith("-"):
                    idx += 1  # duration argument
            elif base == "env":
                while idx < n and (tokens[idx].startswith("-") or ENV_ASSIGN_RE.match(tokens[idx])):
                    idx += 1
            elif base == "sudo":
                while idx < n and tokens[idx].startswith("-"):
                    if tokens[idx] in {"-u", "-g", "-C", "-D", "-h", "-p", "-R", "-T", "-U"}:
                        idx += 2
                    else:
                        idx += 1
            elif base == "command":
                while idx < n and tokens[idx] in {"-p", "-v", "-V"}:
                    idx += 1
            continue
        break
    return tokens[idx:]


def check_rm(args: List[str]) -> Optional[str]:
    recursive = False
    force = False
    for tok in args:
        if tok == "--":
            break
        if tok == "--recursive":
            recursive = True
        elif tok == "--force":
            force = True
        elif tok.startswith("-") and not tok.startswith("--") and len(tok) > 1:
            flags = tok[1:]
            if "r" in flags or "R" in flags:
                recursive = True
            if "f" in flags:
                force = True
    if recursive and force:
        return "Blocked by repo safety hook: `rm -rf` (recursive force delete) is not allowed."
    return None


def check_git(args: List[str]) -> Optional[str]:
    idx = 0
    n = len(args)
    while idx < n:
        tok = args[idx]
        if tok in GIT_VALUE_FLAGS:
            idx += 2
            continue
        if any(tok.startswith(flag + "=") for flag in GIT_VALUE_FLAGS if flag.startswith("--")):
            idx += 1
            continue
        if tok.startswith("-"):
            idx += 1
            continue
        if tok == "push":
            return "Blocked by repo safety hook: `git push` is not allowed. Leave commits local for the user to push."
        return None
    return None


def check_gh(args: List[str]) -> Optional[str]:
    # Locate the first positional subcommand (skip global flags like -R owner/repo).
    idx = 0
    n = len(args)
    positional: List[str] = []
    while idx < n:
        tok = args[idx]
        if tok in {"-R", "--repo", "--hostname"}:
            idx += 2
            continue
        if tok.startswith("--repo=") or tok.startswith("--hostname="):
            idx += 1
            continue
        if tok.startswith("-"):
            idx += 1
            continue
        positional.append(tok)
        idx += 1
        if len(positional) >= 2:
            break

    if len(positional) >= 2 and positional[0] == "pr" and positional[1] == "create":
        return "Blocked by repo safety hook: creating pull requests (`gh pr create`) is not allowed."

    if positional and positional[0] == "api":
        rest = args[1:]
        joined = " ".join(rest)
        method_post = False
        has_field = False
        endpoint = ""
        i = 0
        while i < len(rest):
            t = rest[i]
            if t in {"-X", "--method"} and i + 1 < len(rest):
                if rest[i + 1].upper() == "POST":
                    method_post = True
                i += 2
                continue
            if t.startswith("--method=") and t.split("=", 1)[1].upper() == "POST":
                method_post = True
                i += 1
                continue
            if t in {"-f", "-F", "--field", "--raw-field"}:
                has_field = True
                i += 2
                continue
            if t.startswith("-") or t == "api":
                i += 1
                continue
            if not endpoint:
                endpoint = t
            i += 1

        if "createPullRequest" in joined:
            return "Blocked by repo safety hook: creating pull requests via `gh api` is not allowed."
        if re.search(r"(?:^|/)repos/[^/]+/[^/]+/pulls/?$", endpoint) and (method_post or has_field):
            return "Blocked by repo safety hook: creating pull requests via `gh api` is not allowed."
    return None


def check_http_client(binary: str, args: List[str]) -> Optional[str]:
    for tok in args:
        if GITHUB_HOST_RE.search(tok):
            return (
                f"Blocked by repo safety hook: use the `gh` CLI instead of `{binary}` "
                "for GitHub requests."
            )
    return None


def inspect_command(command: str) -> Optional[str]:
    # Also scan inside simple command substitutions $(...) and backticks.
    candidates: List[str] = [command]
    for match in re.finditer(r"\$\(([^()]+)\)", command):
        candidates.append(match.group(1))
    for match in re.finditer(r"`([^`]+)`", command):
        candidates.append(match.group(1))

    for candidate in candidates:
        for segment in split_segments(candidate):
            tokens = strip_wrappers(tokenize(segment))
            if not tokens:
                continue
            binary = os.path.basename(tokens[0])
            args = tokens[1:]
            reason: Optional[str] = None
            if binary == "rm":
                reason = check_rm(args)
            elif binary == "git":
                reason = check_git(args)
            elif binary == "gh":
                reason = check_gh(args)
            elif binary in HTTP_CLIENTS:
                reason = check_http_client(binary, args)
            if reason:
                return reason
    return None


def parse_payload(payload: dict) -> Tuple[str, str]:
    """Return (caller_kind, command_line)."""
    if "toolCall" in payload and isinstance(payload["toolCall"], dict):
        args = payload["toolCall"].get("args") or {}
        return "antigravity", str(args.get("CommandLine") or "")
    if "tool_input" in payload and isinstance(payload["tool_input"], dict):
        return "claude", str(payload["tool_input"].get("command") or "")
    return "unknown", ""


def emit_decision(caller: str, deny_reason: Optional[str]) -> None:
    if caller == "claude":
        if deny_reason:
            out = {
                "hookSpecificOutput": {
                    "hookEventName": "PreToolUse",
                    "permissionDecision": "deny",
                    "permissionDecisionReason": deny_reason,
                }
            }
        else:
            out = {}
    else:
        if deny_reason:
            out = {"decision": "deny", "reason": deny_reason}
        else:
            out = {"decision": "allow"}
    sys.stdout.write(json.dumps(out) + "\n")


def main() -> int:
    try:
        raw = sys.stdin.read()
        payload = json.loads(raw) if raw.strip() else {}
    except Exception:
        # Fail open on malformed stdin so we never break unrelated tool calls.
        sys.stdout.write('{"decision": "allow"}\n')
        return 0

    caller, command = parse_payload(payload)
    if not command:
        emit_decision(caller, None)
        return 0

    reason = inspect_command(command)
    emit_decision(caller, reason)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
