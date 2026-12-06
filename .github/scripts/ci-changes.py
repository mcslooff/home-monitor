"""Decide whether a push/PR needs a build; uncertainty always requires one."""

import json
import os
from pathlib import Path
import subprocess


def requires_build(event_name, event, git_output):
    if event_name == "pull_request":
        base = event["pull_request"]["base"]["sha"]
        head = event["pull_request"]["head"]["sha"]
        base = git_output(["merge-base", base, head]).decode().strip()
    elif event_name == "push":
        base, head = event["before"], event["after"]
        # A new branch has no previous tree: compare to the default branch.
        if not base.strip("0"):
            default_branch = event["repository"]["default_branch"]
            base = git_output([
                "merge-base", f"refs/remotes/origin/{default_branch}", head
            ]).decode().strip()
    else:
        return True

    # No rename detection: moving code to a docs path must still trigger a build.
    paths = git_output(["diff", "--no-renames", "--name-only", "-z", base, head]).split(b"\0")
    paths = [path for path in paths if path]
    return not paths or any(
        not (path.endswith(b".md") or path.startswith(b"docs/")) for path in paths
    )


def main():
    try:
        event = json.loads(Path(os.environ["GITHUB_EVENT_PATH"]).read_text())
        required = requires_build(
            os.environ["GITHUB_EVENT_NAME"],
            event,
            lambda args: subprocess.check_output(["git", *args]),
        )
    except (KeyError, ValueError, OSError, subprocess.SubprocessError):
        # Missing history, unexpected payload or Git errors must not skip checks.
        required = True
    with Path(os.environ["GITHUB_OUTPUT"]).open("a") as output:
        output.write(f"build_required={str(required).lower()}\n")
    print("Build required" if required else "Documentation only: build not required")


if __name__ == "__main__":
    main()
