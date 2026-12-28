## Agent navigation

- **Windows cleanup**: use `pwsh -File .\scripts\clean-build.ps1` from the main checkout. Read `docs/agents/android-dev.md` before cleaning or retiring a worktree. Target only idle, authorized checkouts. Use the script's `-Worktree NAME -RemoveWorktree` workflow for managed worktrees. Never send build outputs to the Recycle Bin or force-remove a dirty worktree.

- **UI prototypes & visual acceptance** (before changing any page UI, redesigning a layout, or taking visual proof screenshots): read `docs/agents/prototypes.md` first. Use the second-round confirmed decisions and visual prototypes as the current baseline, with the first-round A-version prototype for information architecture and task flows; do not implement from ticket text alone or treat existing screenshots as the design source.
- **Issue tracker** (reading, claiming, linking, or closing GitHub issues/specs in `Choco-emmm/jinchi`): see `docs/agents/issue-tracker.md`.
- **Domain vocabulary & ADRs** (before exploring or naming domain concepts): read `GLOSSARY.md`, `docs/adr/`, and `docs/agents/domain.md`.
- **Architecture & seams** (locating packages, `AppContainer` ports, UI routes, or bumping Room schema versions): see `docs/architecture.md`.
- **Build, lint & Windows CLI** (Gradle, ADB, git hooks, PowerShell, recording or resuming multi-agent integrations): see `docs/agents/android-dev.md`.
- **Physical Android testing** (selecting a handset for manual verification): use the always-connected USB backup phone by default, discover it with `adb devices -l`, and pass its serial explicitly with `adb -s <serial>` or the script `-Serial` option. Use the main phone only when the user says it is connected and available; wireless debugging may be off at any time. See `docs/agents/android-dev.md`.
- **Release & static distribution** (bumping versions, shipping an APK, server/CI secrets): see `docs/release.md`.
- **Testing & Robolectric/Compose** (writing or debugging JVM, Room, DataStore, or Compose UI tests): see `docs/agents/android-testing.md`.
- **AI vision troubleshooting** (vision capability overrides, probe cache, or image capture failures): see `docs/agents/ai-vision.md`.
