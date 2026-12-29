#!/usr/bin/env bash
# Only an explicit --deploy changes the running service. --check is read-only.
set -euo pipefail
umask 077

script_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
if [[ $# == 0 || ${1:-} == --help || ${1:-} == -h ]]; then
    exec python3 -B "$script_dir/deploy.py" --help
fi

state="${XDG_STATE_HOME:-$HOME/.local/state}/home-monitor/dev-deploy"
[[ ! -L "$state" ]] || { echo "State directory must not be a symlink." >&2; exit 1; }
mkdir -p -- "$state"
[[ -O "$state" && -d "$state" ]] || { echo "State directory must belong to this user." >&2; exit 1; }
chmod 700 -- "$state"
[[ ! -L "$state/.deploy.lock" ]] || { echo "Lock must not be a symlink." >&2; exit 1; }
exec 9>"$state/.deploy.lock"
flock -n 9 || { echo "Another dev deployment is already running." >&2; exit 75; }

python3 -B "$script_dir/deploy.py" "$@"
