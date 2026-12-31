#!/bin/sh
# Brings this folder up to date with GitHub when a Codex or Claude session opens.
# It only ever moves forward: it never stashes, resets, deletes or overwrites anything.
# By hand, in any shell: git -c "alias.sync=!sh tools/sync.sh" sync

[ "$CLAUDE_CODE_REMOTE" = "true" ] && exit 0   # cloud sessions manage their own branch
cd "$(git rev-parse --show-toplevel)" || exit 0
export GIT_TERMINAL_PROMPT=0 GCM_INTERACTIVE=never
say() { echo "AURUM sync: $*"; }

if ! git fetch --quiet --prune origin 2>/dev/null; then
    say "could not reach GitHub, or git may not write here. This copy may be OLD. Fetch before editing."
    exit 0
fi

branch=$(git symbolic-ref --quiet --short HEAD || echo "(no branch)")
dirty=$(git status --porcelain --untracked-files=no | wc -l | tr -d ' ')
[ "$dirty" -gt 0 ] && say "$dirty changed file(s) are not committed. They were left alone."

# A finished branch (all of it already in main) hands over to main.
if [ "$branch" != main ] && [ "$branch" != "(no branch)" ] && [ "$dirty" -eq 0 ] &&
    [ "$(git rev-parse --git-dir)" = "$(git rev-parse --git-common-dir)" ] &&
    git merge-base --is-ancestor HEAD origin/main &&
    [ "$(git rev-parse HEAD)" != "$(git rev-parse origin/main)" ]; then
    if git switch --quiet main 2>/dev/null; then
        say "$branch is already merged, so this folder is back on main."
        branch=main
    fi
fi

if [ "$branch" = main ]; then
    git merge --ff-only --quiet origin/main >/dev/null 2>&1 ||
        say "main could not move forward. Look at 'git status' before editing."
fi

behind=$(git rev-list --count HEAD..origin/main)
ahead=$(git rev-list --count origin/main..HEAD)
if [ "$behind" -eq 0 ]; then
    say "$branch matches the newest main on GitHub ($(git log -1 --format='%h %s' origin/main))."
else
    say "$branch is $behind commit(s) BEHIND GitHub. Bring origin/main in before editing."
fi
[ "$ahead" -gt 0 ] && say "$branch has $ahead commit(s) that are not in main yet."
exit 0
