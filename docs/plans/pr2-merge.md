# Plan: make PR #2 safe to merge, then merge it

PR: https://github.com/AndSni/SysReadout-Launcher/pull/2 (branch `samtremblo:contact-search`, maintainer edits allowed).

## Test results (2026-12-01, PR #2 merged into `main` at 52e5b5a)

| Check | Result |
|---|---|
| Merge | One conflict only: `metadata/en-US/changelogs/7.txt`. `app/build.gradle.kts` merges silently to 0.2.5 / 7, which is already released. |
| `assembleDebug` | PASS |
| `testDebugUnitTest` | PASS: 90 tests, 0 failures |
| `lintDebug` | NOT RUN: the local lint crashes on JDK 25 (`25.0.4.1`). Not a PR defect. |
| Emulator API 34 (8 areas) | PASS: search, contacts, Google fallback, shortcuts, history, gestures, persistence. No crash, no ANR. |
| Emulator API 37 (8 areas) | 7 PASS, 1 FAIL: a bad backup file locks all settings (see M1). |
| Security review | 0 critical, 0 high, 2 medium, 6 low. |

## Decision

Do not merge the PR as it is. Fix the items in step 2 on the PR branch, verify again, then merge.
A merge to `main` does not publish a release: F-Droid builds only `v*` tags (`UpdateCheckMode: Tags`).

## Steps

### 1. Update the PR branch
1. Merge `origin/main` into the PR branch.
2. Keep the changelog of `main` in `metadata/en-US/changelogs/7.txt`.
3. Move the PR changelog text to `metadata/en-US/changelogs/8.txt` (500 characters maximum).
4. Set `versionCode = 8` and `versionName = "0.2.6"` in `app/build.gradle.kts`.
5. Do not change `.fdroid.yml`. Pin the build after the release, as usual.

### 2. Fix the findings
| Id | Severity | Fix | Files |
|---|---|---|---|
| M1 | Medium, reproduced | In `restore()`, write a value only when its type is the type of the known key. Make `read()` use a safe typed get that falls back to the default. Add a unit test with a wrong-type backup. | `data/SettingsStore.kt`, `data/Backup.kt`, `BackupTest.kt` |
| M2 | Medium | Apply `ShellPolicy` in `DirectShell.exec()` and `DirectShell.readFile()`, the same as in `ShellService`. Change the KDoc reference `ShizukuTest` to `ShellPolicyTest`. | `monitor/DirectShell.kt`, `monitor/ShellExec.kt` |
| L1 | Low | Replace the `/proc` path regex with an exact list: `/proc/net/tcp`, `tcp6`, `udp`, `udp6`, `/proc/loadavg`, `/proc/stat`. Remove `$` from the unquoted COMPONENT class. Extend `ShellPolicyTest` (for example, `/proc/self/root/...` must fail). | `monitor/ShellExec.kt`, `ShellPolicyTest.kt` |
| L2 | Low | In `Fonts.userFile()`, refuse a font id that fails `Backup.fontName()` or contains `/`. | `ui/Fonts.kt` |
| L3 | Low | Set `MAX_BACKUP_BYTES` to 16 MB. Catch `OutOfMemoryError` in `restoreBackup()` and return an error text. | `LauncherViewModel.kt` |
| L4 | Low | Move `hidden_contacts` to a separate small store. Exclude that store in `backup_rules.xml` and `data_extraction_rules.xml`. | `data/SettingsStore.kt`, `res/xml/*.xml` |
| L5 | Low | Correct the "sort by history" note and the `Backup` KDoc: the backup file includes launch history. | `ui/settings/SettingsScreen.kt`, `data/Backup.kt` |
| Nit | - | Move the two misplaced KDoc comments in `LauncherViewModel.kt`. | `LauncherViewModel.kt` |

Added to this round by the user (2026-12-01):
| Id | Fix | Files |
|---|---|---|
| L6 | `PinShortcutActivity` shows a confirmation dialog (the shortcut label and the source app name) before `accept()`. Cancel declines the request. Widget requests stay declined. | `apps/PinShortcutActivity.kt`, manifest theme if necessary |
| Private rows | Add `env`, `gnss`, `alarm`, `today`, `steps`, `month`, `debug` to `LockScreen.PRIVATE_ROWS`, after you check each id against `ProbeCatalog`. Update the "private snapshot" note text. | `system/LockScreen.kt`, `ui/settings/SettingsScreen.kt` |
| A11y | Make the "search google for" row in the drawer and the "log background" toggle label visible to accessibility services (merged semantics, a role, and a click label). | `ui/Drawer.kt`, the shared `Toggle` composable |

Still deferred: the completion text keeps the case of the typed text. With some presets, the settings page and dialogs keep the default colours.

### 3. Verify
1. Run `testDebugUnitTest` and `assembleDebug` on the updated branch.
2. Run lint in GitHub Actions (`android.yml`), or locally with JDK 17 or 21.
3. Run the `validator` (with this plan file) and the `security-tester` in parallel. Repeat until PASS with no open critical or high finding.
4. Emulator API 37: run the backup round trip again and the bad-backup case. The expected result is that the wrong-type value is skipped and the settings still work.
5. Emulator API 34: a short smoke test (home, drawer, contacts, shortcut).

### 4. Merge
1. Push the fix commits to the PR branch, with a PR comment that lists the changes.
2. Merge with a merge commit, so that the 19 feature commits and the author credit stay.
3. Do not tag a release in this task. Tag `v0.2.6` and pin F-Droid as a separate step.
