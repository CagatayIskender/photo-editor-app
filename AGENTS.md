# Working on AURUM

Shared instructions for every coding agent (Codex and Claude read the same file; `CLAUDE.md` only points here). Change the rules here, nowhere else. This repository is public: no secrets, personal details or business plans in it.

## Start and finish

GitHub `main` is the only source of truth. More than one app works on this code, so old copies are the main risk.

1. **Start from the newest main.** `tools/sync.sh` runs when a session opens and prints the result. If it did not run, or it reports a problem, run it yourself: `git -c "alias.sync=!sh tools/sync.sh" sync`. Do not edit until the folder is up to date or you know why it is not.
2. **Never lose work.** If there are uncommitted changes you did not make, leave them alone and say so. No `reset --hard`, `clean`, `stash drop` or force-push to get past them.
3. **Work on a branch** made from `origin/main`, never on `main` itself. One subject per branch. If another session is using this folder, use a separate `git worktree`.
4. **Finish on GitHub.** Commit, push, open a pull request, check it, merge it, then return to `main` and sync. Work that is only on this computer does not exist for the other app. If you must stop early, push the branch and say where it is.

In the Codex sandbox on Windows, `.git` and the GitHub sign-in are out of reach. Ask to run `git fetch`, `commit`, `push` and `gh` outside the sandbox; do not work around a refusal.

## The product

- A photo and video editor. iOS (SwiftUI, Core Image/Metal) and Android (Kotlin, Compose) stay at parity. `README.md` and `android/README.md` explain the layout and conventions.
- For a worldwide audience, in English and Turkish. Every new string needs both.
- Quiet luxury: film looks are the signature, motion is calm and slows to a stop, and reduced motion is respected.
- Everything is original. Take no names, screens or assets from other apps.

## Decisions that stand

Bring a proposal to the owner instead of building against these.

- Everything runs on the device: no server, account, paid AI provider or credits, and no generative portraits. Photos never leave the phone.
- The free trial is 7 days. Print finishes at saving are free.
- Ask the owner first for: spending, store submission, publishing legal pages, messages to other people, and anything that cannot be undone. Merging a checked pull request needs no approval.

## Code rules

- Shared maths lives twice, in `Packages/AurumCore` (Swift) and `android/core` (Kotlin). Change both together, with matching tests.
- Never delete a look id (see `tools/retired_looks.json`).
- Never hand-edit generated Android files. Change the source, then run `python android/tools/sync_android_assets.py`.

## Testing

No tests on GitHub: Actions stay switched off, and no workflow gets a new trigger. On Windows, from the repository root:

```powershell
powershell -ExecutionPolicy Bypass -File tools\test-local.ps1        # shared Swift and Kotlin tests
powershell -ExecutionPolicy Bypass -File tools\test-local.ps1 -App   # the same, plus the Android app build
```

The iOS app compiles only on a Mac. Say plainly what was not tested; never call untested work done.
