#!/usr/bin/env bash
set -euo pipefail
version=$(cat VERSION)
valid='^(0|[1-9][0-9]{0,3})\.(0|[1-9][0-9]{0,2})\.(0|[1-9][0-9]{0,2})$'
code() {
    [[ $1 =~ $valid ]] || return 1
    local major=${BASH_REMATCH[1]} minor=${BASH_REMATCH[2]} patch=${BASH_REMATCH[3]}
    (( major <= 2099 && (major || minor || patch) )) || return 1
    echo $((major * 1000000 + minor * 1000 + patch))
}
current=$(code "$version") || { echo "Invalid Android VERSION" >&2; exit 1; }
if [[ $# -gt 0 ]]; then
    [[ $1 == "v$version" ]] || { echo "Tag must match VERSION" >&2; exit 1; }
    if [[ -n ${2:-} ]]; then
        previous=$(code "${2#v}") || { echo "Invalid previous release" >&2; exit 1; }
        (( current > previous )) || { echo "Version must increase" >&2; exit 1; }
    fi
fi
echo "$current"
