#!/usr/bin/env python3
"""Cross-agent PreToolUse command guard for Antigravity and Claude Code.

Asks the user to approve:
- recursive `rm`, with or without force (e.g. `rm -r`, `rm -rf`, `rm --recursive --force`), unless it is the
  whole command and everything it deletes is given by its full path inside an agent's scratchpad folder

Blocks:
- `git push`
- pull request creation (`gh pr create` / `gh pr new`, `gh api` creating a PR)
- direct HTTP calls (`curl`, `wget`, `http`, `httpie`) to github.com / api.github.com

Looks through subshells, `{ }` groups, `if`/`for`/`while` bodies, `$(...)`, backticks, heredocs,
wrappers (`sudo`, `nice`, `xargs`, ...), `eval`, `find -exec` and `bash -c`.

This is a safety net against mistakes, not a sandbox: it cannot see commands inside script files,
aliases, variables, other languages, or text piped into a shell.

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


# Commands that run the command given in their arguments, mapped to their options that take a separate value.
WRAPPERS = {
    "sudo": {"-u", "-g", "-C", "-D", "-h", "-p", "-R", "-T", "-U"},
    "doas": {"-u", "-C"},
    "env": {"-u", "--unset", "-C", "--chdir"},
    "nice": {"-n", "--adjustment"},
    "ionice": {"-c", "--class", "-n", "--classdata"},
    "stdbuf": {"-i", "--input", "-o", "--output", "-e", "--error"},
    "xargs": {"-I", "-n", "-P", "-L", "-d", "-s", "-a", "-E", "--max-args", "--max-procs", "--max-lines",
              "--delimiter", "--max-chars", "--arg-file", "--replace"},
    "timeout": {"-s", "--signal", "-k", "--kill-after"},
    "time": {"-f", "--format", "-o", "--output"},
    "exec": {"-a"},
    "command": set(),
    "nohup": set(),
    "setsid": set(),
    "builtin": set(),
    "busybox": set(),
}
# Shell words that may stand directly before a command.
KEYWORDS = {"if", "then", "elif", "else", "while", "until", "do", "!", "{", "}", "coproc"}
SHELLS = {"bash", "sh", "zsh", "dash", "ksh", "ash"}
SHELL_VALUE_FLAGS = {"-o", "+o", "-O", "+O", "--rcfile", "--init-file"}
MAX_DEPTH = 8


class NeedsApproval(str):
    """A reason to ask the user first; a plain string is a reason to block."""


def strongest(findings: Iterable[Optional[str]]) -> Optional[str]:
    """The first reason to block, otherwise the first reason to ask: approving one part must not let another through."""
    ask: Optional[str] = None
    for finding in findings:
        if finding and not isinstance(finding, NeedsApproval):
            return finding
        ask = ask or finding
    return ask


HEREDOC_RE = re.compile(r"(?<!<)<<(?!<)(-?)\s*(['\"]?)([A-Za-z_][A-Za-z0-9_]*)\2")
HTTP_CLIENTS = {"curl", "wget", "http", "https", "httpie"}
GITHUB_HOST_RE = re.compile(r"(?:^|://|[./@])(?:api\.)?github\.com(?::\d+)?(?:/|$|\b)", re.IGNORECASE)
ENV_ASSIGN_RE = re.compile(r"^[A-Za-z_][A-Za-z0-9_]*=.*$")

# Git global flags that take a separate value token before the subcommand.
GIT_VALUE_FLAGS = {"-C", "-c", "--git-dir", "--work-tree", "--namespace", "--super-prefix", "--config-env"}

# `gh api` flags that take a separate value token.
GH_API_VALUE_FLAGS = {"-H", "--header", "-q", "--jq", "-t", "--template", "--cache", "-p", "--preview", "--hostname"}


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
        # A comment runs to the end of the line; its quotes must not affect the lines after it.
        if ch == "#" and (not buf or buf[-1].isspace()):
            while i < n and cmd[i] != "\n":
                i += 1
            continue
        # Command separators outside quotes; parentheses open and close subshells
        if ch in (";", "\n", "(", ")"):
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
    """Remove leading shell keywords, env assignments and wrapper commands to expose the real binary."""
    idx = 0
    n = len(tokens)
    while idx < n:
        tok = tokens[idx]
        if tok in KEYWORDS or ENV_ASSIGN_RE.match(tok):
            idx += 1
            continue
        if tok == "function":
            idx += 2  # `function name { ...`
            continue
        base = os.path.basename(tok)
        if base not in WRAPPERS:
            break
        idx += 1
        while idx < n and tokens[idx].startswith("-"):
            idx += 2 if tokens[idx] in WRAPPERS[base] else 1
        if base == "timeout" and idx < n:
            idx += 1  # duration argument
    return tokens[idx:]


# The temporary folder of an agent session, such as /tmp/claude-1000/s/123/scratchpad/x; not the scratchpad itself.
SCRATCH_RE = re.compile(r"/tmp/claude-\d+/(?:[^/]+/)+scratchpad/[^/].*", re.DOTALL)


def in_scratchpad(path: str) -> bool:
    """Is it a full path in a scratchpad, also after `..` and links that exist now? Not if the shell would still expand it."""
    return path.startswith("/") and not re.search(r"[$`*?\[\]{}<>]", path) and bool(SCRATCH_RE.fullmatch(os.path.realpath(path)))


def only_scratchpad(args: List[str]) -> bool:
    end = args.index("--") if "--" in args else len(args)
    paths = [tok for tok in args[:end] if not tok.startswith("-")] + args[end + 1:]
    return bool(paths) and all(in_scratchpad(path) for path in paths)


def check_rm(args: List[str], alone: bool) -> Optional[str]:
    """[alone]: nothing else in the command can change where the paths lead, such as `ln -s` or `mv` before it."""
    if alone and only_scratchpad(args):
        return None
    for tok in args:
        if tok == "--":
            break
        # GNU rm also accepts unambiguous abbreviations such as `--rec`.
        long_form = len(tok) > 2 and "--recursive".startswith(tok)
        short_form = tok.startswith("-") and not tok.startswith("--") and "r" in tok.lower()
        if long_form or short_form:
            return NeedsApproval("Repo safety hook: recursive delete (`rm -r`) needs your approval. Check the path first.")
    return None


PUSH_REASON = "Blocked by repo safety hook: `git push` is not allowed. Leave commits local for the user to push."


def check_git(args: List[str]) -> Optional[str]:
    idx = 0
    n = len(args)
    while idx < n:
        tok = args[idx]
        if tok in GIT_VALUE_FLAGS:
            # `git -c alias.x=push x` pushes under another name
            if tok == "-c" and idx + 1 < n and re.match(r"alias\..*\bpush\b", args[idx + 1], re.IGNORECASE | re.DOTALL):
                return PUSH_REASON
            idx += 2
            continue
        if any(tok.startswith(flag + "=") for flag in GIT_VALUE_FLAGS if flag.startswith("--")):
            idx += 1
            continue
        if tok.startswith("-"):
            idx += 1
            continue
        if tok in {"push", "send-pack"} or (tok == "subtree" and "push" in args[idx + 1:]):
            return PUSH_REASON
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

    if len(positional) >= 2 and positional[0] == "pr" and positional[1] in {"create", "new"}:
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
            if t.upper() in {"--METHOD=POST", "-XPOST", "-X=POST"}:
                method_post = True
                i += 1
                continue
            # Fields and a request body make `gh api` send a POST by default.
            if t in {"-f", "-F", "--field", "--raw-field", "--input"}:
                has_field = True
                i += 2
                continue
            if re.match(r"-[fF].|--(?:field|raw-field|input)=", t):
                has_field = True
                i += 1
                continue
            if t in GH_API_VALUE_FLAGS:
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


def extract_heredocs(command: str) -> Tuple[str, List[str]]:
    """Separate heredoc bodies from the command, so that a quote inside a body cannot hide what follows it."""
    kept: List[str] = []
    bodies: List[str] = []
    lines = command.split("\n")
    i = 0
    while i < len(lines):
        line = lines[i]
        kept.append(line)
        i += 1
        for dash, _, word in HEREDOC_RE.findall(line):
            end = next((j for j in range(i, len(lines))
                        if (lines[j].lstrip("\t") if dash else lines[j]) == word), None)
            if end is None:
                break  # not a heredoc after all
            bodies.append("\n".join(lines[i:end]))
            i = end + 1
    return "\n".join(kept), bodies


def extract_substitutions(command: str) -> List[str]:
    """Contents of the outermost `$(...)`, `<(...)` and `>(...)`, and of backticks."""
    found: List[str] = []
    i = 0
    while i < len(command) - 1:
        if command[i] in "$<>" and command[i + 1] == "(":
            depth = 1
            j = i + 2
            while j < len(command) and depth:
                depth += {"(": 1, ")": -1}.get(command[j], 0)
                j += 1
            found.append(command[i + 2:j - 1] if depth == 0 else command[i + 2:])
            i = j
        else:
            i += 1
    found.extend(re.findall(r"`([^`]+)`", command))
    return found


def shell_scripts(args: List[str]) -> List[str]:
    """Commands handed to a shell directly: `bash -c '...'` and `bash <<< '...'`."""
    scripts = [args[i + 1] for i in range(len(args) - 1) if args[i] == "<<<"]
    scripts += [a[3:] for a in args if a.startswith("<<<") and len(a) > 3]
    has_c = False
    i = 0
    while i < len(args):
        tok = args[i]
        if tok in SHELL_VALUE_FLAGS:
            i += 2
            continue
        if tok[:1] in {"-", "+"}:
            has_c = has_c or (not tok.startswith("--") and "c" in tok)
            i += 1
            continue
        if has_c:
            scripts.append(tok)
        break
    return scripts


def inspect_tokens(tokens: List[str], depth: int, alone: bool = False) -> Optional[str]:
    """[alone]: these are the whole command line, see [check_rm]."""
    alone = alone and not any(os.path.basename(tok) == "xargs" for tok in tokens)  # it adds paths that cannot be seen here
    tokens = strip_wrappers(tokens)
    if not tokens:
        return None
    binary = os.path.basename(tokens[0])
    args = tokens[1:]
    if binary == "rm":
        return check_rm(args, alone)
    if binary == "git":
        return check_git(args)
    if binary == "gh":
        return check_gh(args)
    if binary in HTTP_CLIENTS:
        return check_http_client(binary, args)
    if binary == "eval":
        return inspect_command(" ".join(args), depth + 1, alone)
    if binary in SHELLS:
        scripts = shell_scripts(args)
        return strongest(inspect_command(script, depth + 1, alone and len(scripts) == 1) for script in scripts)
    if binary == "find":
        return strongest(inspect_tokens(args[i + 1:], depth) for i, tok in enumerate(args)
                         if tok in {"-exec", "-execdir", "-ok", "-okdir"})
    return None


def inspect_command(command: str, depth: int = 0, alone: bool = True) -> Optional[str]:
    if depth > MAX_DEPTH:
        return "Blocked by repo safety hook: the command is nested too deeply to check. Write it more simply."
    command = command.replace("\\\n", "")  # line continuations
    command, bodies = extract_heredocs(command)
    # the words of an unquoted X=`a b` would hide the command after it; what is in the backticks is checked below
    segments = split_segments(re.sub(r"(\b\w+=)`[^`]*`", r"\1_", command))
    nested = extract_substitutions(command) + bodies
    alone = alone and len(segments) == 1 and not nested
    findings = [inspect_tokens(tokenize(segment), depth, alone) for segment in segments]
    findings += [inspect_command(inner, depth + 1, False) for inner in nested]
    return strongest(findings)


def parse_payload(payload: dict) -> Tuple[str, str]:
    """Return (caller_kind, command_line)."""
    if "toolCall" in payload and isinstance(payload["toolCall"], dict):
        args = payload["toolCall"].get("args") or {}
        return "antigravity", str(args.get("CommandLine") or "")
    if "tool_input" in payload and isinstance(payload["tool_input"], dict):
        return "claude", str(payload["tool_input"].get("command") or "")
    return "unknown", ""


def emit_decision(caller: str, reason: Optional[str]) -> None:
    ask = isinstance(reason, NeedsApproval)
    if caller == "claude":
        if reason:
            out = {
                "hookSpecificOutput": {
                    "hookEventName": "PreToolUse",
                    "permissionDecision": "ask" if ask else "deny",
                    "permissionDecisionReason": reason,
                }
            }
        else:
            out = {}
    else:
        if reason:
            # Antigravity: `force_ask` prompts even if the user once chose "Always Allow".
            out = {"decision": "force_ask" if ask else "deny", "reason": reason}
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
