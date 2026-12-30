#!/bin/sh
# The gate every change passes before it is pushed (docs/CODE_REVIEW.md):
#
#   scripts/gate.sh check            build, lint, unit, architecture and end-to-end tests of the committed state
#   scripts/gate.sh review <file>    records the three reviews of the committed state, written down in <file>
#   scripts/gate.sh status           what the committed state still lacks
#   scripts/gate.sh template         an empty review record; keep the filled-in one outside the work tree
#
# What passed is remembered in the git directory of this clone, so it is never committed: the tests per content (git
# tree), the review per commit, since the reviewers read how the content came about too. The pre-push hook (.githooks/pre-push) refuses a push without both.
set -eu

fail() {
    echo "gate: $*" >&2
    exit 1
}

record=${2:-}
case "$record" in "" | /*) ;; *) record=$(pwd)/$record ;; esac
root=$(git rev-parse --show-toplevel)
cd "$root"
marks=$(git rev-parse --git-common-dir)/petek-gate

clean() {
    changes=$(git status --porcelain)
    [ -z "$changes" ] || fail "commit first: the gate judges what is committed, and the work tree also has
$changes"
}

tree() {
    git rev-parse "$1^{tree}"
}

# The record answers for all three reviewers, and every serious finding in it has an end.
complete() {
    tr -d '\r*`' <"$1" | awk '
        function trim(text) { gsub(/^[ \t]+|[ \t]+$/, "", text); return text }
        function wrong(why) { print "gate: " why > "/dev/stderr"; bad = 1 }
        /^[ \t]*Reviewer [ABC]:/ {
            line = trim($0)
            said = tolower(trim(substr(line, 12)))
            if (said != "" && said !~ /^not run/) read[substr(line, 10, 1)] = 1
            next
        }
        /\|/ {
            line = trim($0)
            sub(/^\|/, "", line)
            sub(/\|$/, "", line)
            cells = split(line, cell, "|")
            if (cells < 4) { wrong("a row needs finding, severity, reviewer and outcome: " $0); next }
            outcome = trim(cell[cells])
            severity = tolower(trim(cell[cells - 2]))
            if (severity == "severity" && tolower(outcome) == "outcome") next
            if (line ~ /^[-: |]+$/) next
            if (severity !~ /^(blocker|major|minor)$/) wrong("the severity is blocker, major or minor: " $0)
            else if (severity == "minor" && tolower(outcome) !~ /^(fixed in |not confirmed: *[^ ])|tech_debt/)
                wrong("a minor finding ends as a serious one does, or in docs/TECH_DEBT.md: " $0)
            else if (severity != "minor" && tolower(outcome) !~ /^(fixed in [0-9a-f][0-9a-f][0-9a-f][0-9a-f][0-9a-f][0-9a-f][0-9a-f]|not confirmed: *[^ ])/)
                wrong("a serious finding ends with \"fixed in <commit>\" or \"not confirmed: <why>\": " $0)
        }
        END {
            for (at = 1; at <= 3; at++) {
                who = substr("ABC", at, 1)
                if (!read[who]) wrong("no line \"Reviewer " who ": <what was read, how many findings>\"")
            }
            exit bad
        }'
}

case "${1:-status}" in
check)
    clean
    tested=$(tree HEAD)
    # Test names, and so class files, have letters outside a to z.
    [ "$(locale charmap 2>/dev/null)" = UTF-8 ] || export LC_ALL=C.UTF-8
    sh scripts/test-gate.sh
    # No Gradle task covers the npm launcher.
    node --test launcher/test/*.test.js
    ./gradlew spotlessCheck build --console=plain
    ./gradlew e2eTest --console=plain
    clean
    [ "$(tree HEAD)" = "$tested" ] || fail "something was committed while the tests ran, so they say nothing about it: run it again"
    mkdir -p "$marks"
    : >"$marks/$tested.check"
    echo "gate: check passed for $(git rev-parse --short HEAD)"
    ;;
review)
    [ -f "$record" ] || fail "usage: scripts/gate.sh review <file>, start from scripts/gate.sh template"
    clean
    complete "$record" || exit 1
    mkdir -p "$marks"
    cp "$record" "$marks/$(git rev-parse HEAD).review"
    echo "gate: review recorded for $(git rev-parse --short HEAD)"
    ;;
status)
    missing=""
    [ -f "$marks/$(tree HEAD).check" ] || missing="scripts/gate.sh check"
    [ -f "$marks/$(git rev-parse HEAD).review" ] || missing="${missing:+$missing, }scripts/gate.sh review <file>"
    [ -z "$missing" ] || fail "$(git rev-parse --short HEAD) still needs: $missing (docs/CODE_REVIEW.md)"
    echo "gate: $(git rev-parse --short HEAD) passed"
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
