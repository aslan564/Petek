#!/bin/sh
# Tests the gate, the pre-push hook and its installation in a throw-away clone. `scripts/gate.sh check` runs it.
set -eu

source=$(cd "$(dirname "$0")/.." && pwd)
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
# Nothing of the caller's git settings, and no outer repository when git itself started this.
unset GIT_DIR GIT_WORK_TREE GIT_INDEX_FILE 2>/dev/null || true
export GIT_CONFIG_GLOBAL=/dev/null GIT_CONFIG_NOSYSTEM=1

failures=0
expect() {
    wanted=$1
    what=$2
    shift 2
    if "$@" >"$work/out" 2>&1; then got=yes; else got=no; fi
    if [ "$got" != "$wanted" ]; then
        echo "FAILED: $what (wanted $wanted, got $got)"
        cat "$work/out"
        failures=$((failures + 1))
    fi
}
commit() {
    mkdir -p "$(dirname "$1")"
    echo "$2" >"$1"
    git add -A
    git commit -qm "$1"
}

git init -q --bare "$work/remote.git"
git init -q -b develop "$work/clone"
cd "$work/clone"
git config user.email test@example.com
git config user.name Test
mkdir -p scripts .githooks sub launcher/test
echo 'if (require("fs").existsSync("../break-launcher")) throw 1;' >launcher/test/a.test.js
cp "$source"/scripts/gate.sh "$source"/scripts/install-hooks.sh scripts/
cp "$source"/.githooks/pre-push .githooks/
echo 'exit 0' >scripts/test-gate.sh
printf '#!/bin/sh\n[ ! -f ../commit-now ] || { rm ../commit-now; echo x >late.kt; git add -A; git commit -qm late; }\n[ ! -f ../break ]\n' >gradlew
chmod +x gradlew scripts/*.sh
commit sub/start.kt start
git remote add origin "$work/remote.git"
push() { git push -q origin "HEAD:${1:-develop}"; }

# Installing
echo '#!/bin/sh' >.git/hooks/pre-push
sh scripts/install-hooks.sh 2>/dev/null
expect no "a hook of somebody else is replaced" grep -q petek .git/hooks/pre-push
rm .git/hooks/pre-push
sh scripts/install-hooks.sh >/dev/null
expect yes "the hook is installed" test -x .git/hooks/pre-push

# Records
good='Reviewer A: all, 1 finding\nReviewer B: all, none\nReviewer C: all, none\n'
record() { printf "$good$1\n" >"$work/record.md"; scripts/gate.sh review "$work/record.md"; }
for row in '| f | blocker | A | open |' '| f | major | A | |' '| f | **major** | A | open |' '| f | `blocker` | A | still open |' \
    '| f | major | A | fixed |' '| f | critical | A | fixed in abcdef1 |' ' f | major | A | not fixed' '| f | minor | A | open |' \
    '| f | major | A | not confirmed |' '| f | - | A | open |' '| f | severity | A | open |' '| f | minor | A | later |' \
    '| f | minor | A | open, not yet in TECH_DEBT |' '| f | minor | A | fixed in the next commit |' '| f | major | A | moved to docs/TECH_DEBT.md |'; do
    expect no "accepted: $row" record "$row"
done
for row in '' '| f | major | A | Fixed in `abcdef1` |' '| a | b | major | A | not confirmed: the test stays green |' \
    '| f | minor | A | moved to docs/TECH_DEBT.md |'; do
    expect yes "refused: $row" record "$row"
done
rm -f .git/petek-gate/*
scripts/gate.sh template >"$work/record.md"
expect no "an empty template is accepted" scripts/gate.sh review "$work/record.md"
printf 'Reviewer A: x\nReviewer B: not run\nReviewer C: x\n' >"$work/record.md"
expect no "a review that was not run is accepted" scripts/gate.sh review "$work/record.md"

# Pushing
expect no "unchecked code is pushed" push
touch "$work/break"
expect no "a failing build passes" scripts/gate.sh check
rm "$work/break"
touch "$work/break-launcher"
expect no "a failing launcher test passes" scripts/gate.sh check
rm "$work/break-launcher"
touch "$work/commit-now"
expect no "a commit made during the tests is marked" scripts/gate.sh check
(cd sub && expect yes "check from a folder below" ../scripts/gate.sh check)
expect no "the mark lies outside the clone" test -e "$work/.git"
expect no "code without a review is pushed" push
expect yes "a review is recorded" record ''
expect yes "code that passed is pushed" push
commit key.txt secret
git rm -q key.txt
git commit -qm gone
expect no "a file that came and went on top of what passed is pushed" push
commit notes.md zero
expect no "a file that came and went below documentation is pushed" push
git reset -q --hard origin/develop
for page in README.md docs/PLAN.md; do
    commit $page one
    expect no "$page, which the build reads, is pushed" push
    git reset -q --hard origin/develop
done
commit notes.md one
expect yes "documentation is pushed" push
commit app/src/main/resources/SKILL.md one
expect no "Markdown the product ships is pushed" push
expect yes "check" scripts/gate.sh check
expect yes "review" record ''
commit notes.md two
expect yes "documentation on top of what passed is pushed to a new branch" push topic
commit key.txt secret
git rm -q key.txt
git commit -qm gone
expect no "a file that came and went is pushed" push
git reset -q --hard origin/topic
commit more.kt more
expect no "new code is pushed" push
expect no "new code is pushed beside a good branch" git push -q origin origin/topic:refs/heads/again HEAD:develop

# Other remotes
git init -q --bare "$work/fork.git"
git remote add fork "$work/fork.git"
commit forked.kt forked
git push -q --no-verify fork HEAD:topic HEAD:main HEAD:fix/develop
git fetch -q fork
expect no "code only a fork has is pushed" push
expect no "code is pushed to an address without a name" git push -q "$work/remote.git" HEAD:develop
mkdir "$work/aslan564"
git clone -q --bare "$work/remote.git" "$work/aslan564/petek.git"
git remote add upstream "$work/aslan564/petek.git"
commit merged.kt merged
git push -q --no-verify upstream HEAD:develop
expect yes "what the project has already is pushed to a fork" git push -q fork HEAD:another

# A git that cannot answer
commit last.kt last
mkdir "$work/bin"
real=$(command -v git)
printf '#!/bin/sh\n[ "$1" != log ] || exit 128\nexec "%s" "$@"\n' "$real" >"$work/bin/git"
chmod +x "$work/bin/git"
expect no "code is pushed when git cannot say what it is" sh -c \
    'echo "HEAD $(git rev-parse HEAD) refs/heads/develop $(git rev-parse origin/develop)" | PATH="$1:$PATH" sh .githooks/pre-push origin' - "$work/bin"

[ "$failures" = 0 ] || exit 1
echo "gate: its own tests passed"
