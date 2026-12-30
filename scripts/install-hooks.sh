#!/bin/sh
# Copies the pre-push hook into this clone's git directory; `./gradlew build` runs it. A copy, not `core.hooksPath`: git
# would then run whatever hooks a branch somebody only looks at brings along. Hooks that are not ours stay as they are.
set -eu

cd "$(git rev-parse --show-toplevel)"
if [ -n "$(git config --get core.hooksPath || true)" ]; then
    echo "The pre-push hook is not installed: core.hooksPath is set. Call .githooks/pre-push from your own hook." >&2
    exit 0
fi
target=$(git rev-parse --git-path hooks)/pre-push
if [ -e "$target" ] && ! grep -q "petek pre-push hook" "$target"; then
    echo "The pre-push hook is not installed: $target is somebody else's. Call .githooks/pre-push from it." >&2
    exit 0
fi
cmp -s .githooks/pre-push "$target" && exit 0
mkdir -p "$(dirname "$target")"
cp .githooks/pre-push "$target.$$"
chmod +x "$target.$$"
mv "$target.$$" "$target"
echo "Installed the pre-push hook (docs/CODE_REVIEW.md)."
