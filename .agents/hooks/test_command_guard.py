#!/usr/bin/env python3
"""Tests for command-guard.py. Run: python3 .agents/hooks/test_command_guard.py"""

import json
import subprocess
import sys
import time
import unittest
from pathlib import Path

GUARD = Path(__file__).with_name("command-guard.py")

SCRATCH = '/tmp/claude-1000/s/123/scratchpad'

# Recursive deletes: the user is asked first.
ASKED = [
    'rm -r x', 'rm -R x', 'rm -rv x', 'rm -r -- x', 'rm -rf x', 'rm -fr x', 'rm -r -f x', 'rm x -Rf', 'rm --recursive --force x',
    'rm --rec --fo x', '\\rm -rf x', '/bin/rm -rf x', 'cd a && rm -rf x', '(cd a && rm -rf x)', 'for i in 1; do rm -rf x; done',
    'sudo rm -rf x', 'echo x | xargs rm -rf', 'echo x | xargs -n 1 -I {} rm -rf {}', 'find . -name x -exec rm -rf {} +',
    "find . -exec sh -c 'rm -rf x' \\;", "bash -c 'rm -rf x'", 'echo $(rm -rf x)', 'X=`echo a b` rm -rf x', "cat <<'EOF' > a\nit's\nEOF\nrm -rf x",
    f'rm -rf {SCRATCH}', f'rm -rf {SCRATCH}/', f'rm -rf {SCRATCH}/../../x', f'rm -rf {SCRATCH}/a x', f'rm -rf {SCRATCH}/a -- /etc',
    f'rm -rf {SCRATCH}/*', f'rm -rf {SCRATCH}/$X', f'rm -rf {SCRATCH}/{{a,../../..}}', f'cd {SCRATCH} && rm -rf a',
    f'echo / | xargs rm -rf {SCRATCH}/a', f'rm -rf {SCRATCH}/a; rm -rf app', '/tmp/x && rm -rf /tmp/x', 'rm -rf /home/me/scratchpad/a', 'rm -rf',
    # in a scratchpad by its name, but the same command makes the path lead elsewhere or moves something there
    f'ln -s /home/me {SCRATCH}/p && rm -rf {SCRATCH}/p/x', f'ln -s / {SCRATCH}/p\nrm -rf {SCRATCH}/p/home', f'mv /home/me/x {SCRATCH}/a; rm -rf {SCRATCH}/a',
    f'ln -s / {SCRATCH}/p; bash -c "rm -rf {SCRATCH}/p/home"', f'bash -c "ln -s / {SCRATCH}/p; rm -rf {SCRATCH}/p/home"',
    f'X="$(ln -s / {SCRATCH}/p)" rm -rf {SCRATCH}/p/home', f'X=`ln -s / {SCRATCH}/p` rm -rf {SCRATCH}/p/home', f'eval "ln -s / {SCRATCH}/p; rm -rf {SCRATCH}/p/home"',
    f'bash <<EOF\nln -s / {SCRATCH}/p\nrm -rf {SCRATCH}/p/home\nEOF', f'ln -s / {SCRATCH}/p | rm -rf {SCRATCH}/p/home', f'(ln -s / {SCRATCH}/p) & rm -rf {SCRATCH}/p/home',
]

# Never allowed, also when combined with something that only needs approval.
BLOCKED = [
    'git push', 'git -C . push origin main', 'git -c a.b=c push', 'git -c alias.p=push p', 'git send-pack origin',
    'git subtree push --prefix=a origin b', 'git \\\n  push', 'gh pr create --fill', 'gh pr new --fill', 'gh -R a/b pr create',
    'gh pr create \\\n  --title x', 'gh api repos/a/b/pulls -f title=x', 'gh api repos/a/b/pulls -ftitle=x',
    'gh api repos/a/b/pulls --field=title=x', 'gh api repos/a/b/pulls --input b.json', 'gh api -X POST repos/a/b/pulls',
    'gh api -XPOST repos/a/b/pulls', 'gh api --method=POST repos/a/b/pulls', "gh api -H 'Accept: x' repos/a/b/pulls -f title=x",
    "gh api graphql -f query='mutation { createPullRequest(input: {}) { clientMutationId } }'", 'curl https://api.github.com/x',
    'wget github.com/a/b', 'true; git push', 'a | git push', 'a & git push', '(git push)', '{ git push; }',
    'if true; then git push; fi', 'while true; do git push; done', '! git push', 'f() { git push; }; f',
    'function f { git push; }', 'case x in a) git push;; esac', 'sudo -u me git push', 'FOO=1 git push', 'env -i A=1 git push',
    'env -u A git push', 'timeout -k 1 5 git push', 'time -p git push', 'nice git push', 'nice -n 5 git push', 'nohup git push',
    'setsid git push', 'stdbuf -o L git push', 'sh -c "git push"', "bash -lc 'cd a && git push'",
    "bash -o pipefail -c 'git push'", "bash --norc -c 'git push'", "bash <<< 'git push'", 'eval git push', "eval 'git push'",
    'bash -c "sh -c \'git push\'"', 'echo "$(git push)"', 'echo "$(echo $(git push))"', 'echo `git push`', 'X=`echo a; b` git push', 'X=`git push` true', 'cat <(git push)',
    "cat <<EOF\ndon't\nEOF\ngit push", "# don't\ngit push", 'bash <<EOF\ngit push\nEOF', 'rm -rf x; git push',
    'git push; rm -rf x', 'rm -rf $(git push)', "bash -c 'rm -r x; git push'", 'find . -exec rm -r {} \\; -exec git push \\;',
]

ALLOWED = [
    f'rm -rf {SCRATCH}/a', f'rm -r {SCRATCH}/a "{SCRATCH}/b c"', f'rm -rf -- {SCRATCH}/a', f"bash -c 'rm -rf {SCRATCH}/a'", f'eval rm -rf {SCRATCH}/a', f'rm -rf {SCRATCH}/a \\\n  {SCRATCH}/b',
    "", "ls -la", "rm x", "rm -f x", "git rm -r x", "rm -- -rf", "find . -name '*.kt' -exec grep x {} +", "find . \\( -name a -o -name b \\)",
    "git status", "git commit -m 'a (b)'", "git stash push", "git log --grep=push", "git log push", "git fetch upstream", "git subtree pull --prefix=a o b",
    "git -c alias.s=status s", "gh pr list", "gh pr view 1", "gh issue list", "gh api repos/a/b/pulls", "gh api repos/a/b/pulls --jq '.[].title'",
    "gh api repos/a/b/issues -f title=x", "curl https://gitlab.com/x", "grep -rn 'rm -rf' .", "echo 'git push'", "echo git push", "echo a#b",
    "bash -c 'git status'", "bash script.sh -c 'git push'", "xargs -n 1 echo git push", "echo $((1 + 2))", "a=(1 2)",
    "./gradlew testDebugUnitTest assembleRelease", "cat <<EOF\ndon't\nEOF\ngit status", "for f in *; do echo \"$f\"; done", "echo \"unterminated",
]


def ask(payload):
    raw = payload if isinstance(payload, str) else json.dumps(payload)
    done = subprocess.run([sys.executable, str(GUARD)], input=raw, capture_output=True, text=True, timeout=10)
    assert done.returncode == 0 and not done.stderr, done.stderr
    return json.loads(done.stdout)


class CommandGuardTest(unittest.TestCase):
    def check(self, commands, claude_decision, antigravity_decision):
        for cmd in commands:
            with self.subTest(cmd):
                claude = ask({"tool_input": {"command": cmd}}).get("hookSpecificOutput", {})
                self.assertEqual(claude_decision, claude.get("permissionDecision"))
                self.assertEqual(antigravity_decision, ask({"toolCall": {"args": {"CommandLine": cmd}}})["decision"])

    def test_blocks_in_both_agents(self):
        self.check(BLOCKED, "deny", "deny")

    def test_asks_before_recursive_delete(self):
        self.check(ASKED, "ask", "force_ask")

    def test_allows(self):
        for cmd in ALLOWED:
            with self.subTest(cmd):
                self.assertEqual({}, ask({"tool_input": {"command": cmd}}))
                self.assertEqual({"decision": "allow"}, ask({"toolCall": {"args": {"CommandLine": cmd}}}))

    def test_follows_links_that_exist(self):
        top = Path(f"/tmp/claude-{time.time_ns()}")
        link = top / "s" / "scratchpad" / "link"
        link.parent.mkdir(parents=True)
        self.addCleanup(lambda: (link.unlink(), [p.rmdir() for p in (link.parent, link.parent.parent, top)]))
        link.symlink_to("/home")
        self.check([f"rm -rf {link}/x", f"rm -rf {link}"], "ask", "force_ask")
        self.assertEqual({}, ask({"tool_input": {"command": f"rm -rf {link.parent}/x"}}))

    def test_malformed_input_does_not_break_the_agent(self):
        self.assertEqual({"decision": "allow"}, ask("not json"))

    def test_deep_nesting_is_refused(self):
        self.assertIn("hookSpecificOutput", ask({"tool_input": {"command": "echo " + "$(" * 20 + "git push" + ")" * 20}}))


if __name__ == "__main__":
    unittest.main()
