#!/bin/sh
# The gate every change passes before it is pushed (docs/CODE_REVIEW.md):
#
#   scripts/gate.sh check            build, lint, unit, architecture and end-to-end tests of the committed state
#   scripts/gate.sh review <file>    records the three reviews of the committed state, written down in <file>
#   scripts/gate.sh status           what the committed state still lacks
#   scripts/gate.sh template         an empty review record
#
# What passed is remembered per content (git tree), in the git directory of this clone, so it is never committed and a
# later change has to pass again. `.githooks/pre-push` refuses a push without both.
set -eu

root=$(git rev-parse --show-toplevel)
marks=$(git rev-parse --git-common-dir)/petek-gate
cd "$root"

fail() {
    echo "gate: $*" >&2
    exit 1
}

clean() {
    [ -z "$(git status --porcelain)" ] || fail "commit first: the gate judges what is committed, and the work tree has other changes"
}

tree() {
    git rev-parse "$1^{tree}"
}

# The record must answer for all three reviewers and leave nothing serious open.
complete() {
    for reviewer in A B C; do
        grep -Eq "^Reviewer $reviewer: *[^ ]" "$1" || fail "$1 has no filled-in line 'Reviewer $reviewer: <what was read, how many findings>'"
    done
    if grep -Eiq '^\|.*\| *(blocker|major) *\|.*\| *open' "$1"; then
        fail "$1 has an open blocker or major finding: fix it, or show that it is not one"
    fi
}

case "${1:-status}" in
check)
    clean
    ./gradlew spotlessCheck build --console=plain
    ./gradlew e2eTest --console=plain
    clean
    mkdir -p "$marks"
    : >"$marks/$(tree HEAD).check"
    echo "gate: check passed for $(git rev-parse --short HEAD)"
    ;;
review)
    [ $# -eq 2 ] && [ -f "$2" ] || fail "usage: scripts/gate.sh review <file>, start from scripts/gate.sh template"
    clean
    complete "$2"
    mkdir -p "$marks"
    cp "$2" "$marks/$(tree HEAD).review"
    echo "gate: review recorded for $(git rev-parse --short HEAD)"
    ;;
status)
    commit=${2:-HEAD}
    missing=""
    [ -f "$marks/$(tree "$commit").check" ] || missing="scripts/gate.sh check"
    [ -f "$marks/$(tree "$commit").review" ] || missing="${missing:+$missing, }scripts/gate.sh review <file>"
    [ -z "$missing" ] || fail "$(git rev-parse --short "$commit") still needs: $missing (docs/CODE_REVIEW.md)"
    echo "gate: $(git rev-parse --short "$commit") passed"
    ;;
template)
    cat <<'RECORD'
Reviewer A:
Reviewer B:
Reviewer C:

| Finding | Severity | Reviewer | Outcome |
|---|---|---|---|
RECORD
    ;;
*)
    fail "unknown command '$1'"
    ;;
esac
