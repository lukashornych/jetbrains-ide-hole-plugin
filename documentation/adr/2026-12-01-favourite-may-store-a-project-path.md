---
title: A favourite may store a project path; otherwise the location popup always opens, with an External section
date: 2026-12-01
updated: 2026-12-01 10:00
status: accepted
kind: feature
issues: []
prs: []
areas: [src/main/java/io/github/lukashornych/hole/idea/model, src/main/java/io/github/lukashornych/hole/idea/storage, src/main/java/io/github/lukashornych/hole/idea/ui]
supersedes: [2026-10-28-favourite-project-path-chosen-at-start]
superseded-by: []
relates: []
---

# A favourite may store a project path; otherwise the location popup always opens, with an External section

A favourite has an optional project path again. With one, it starts there at once. Without one (every favourite saved
before this change), the popup *Start '<name>' in* opens for every start, also when the project has no worktrees. The
popup lists *Project root*, the git worktrees, and an *External* section with *Open External Folder…* and up to ten
recent external folders, which can be removed with an inline X. *Save as Favourite…* in New Sandbox asks whether to
store the typed path. Edit Favourites shows the path row again as an optional field.

## Why

Two needs came up that the previous record had ruled out:

- **Folders outside the project.** Sandboxes are also started in sibling repositories and scratch folders. Doing that
  from a favourite meant opening New Sandbox and retyping the configuration. The popup needed a place for external
  folders, and the folders used last should be one click away.
- **Skipping the question.** A favourite that always runs in one place (often `.`) should not ask where to start.

The previous record dropped the stored path because worktree paths went stale. A stale path that silently starts
somewhere else is still the failure to avoid, so a stored path must be optional and must fail visibly.

### Previous state

See [2026-10-28-favourite-project-path-chosen-at-start](2026-10-28-favourite-project-path-chosen-at-start.md). A
favourite had no path; its config always held `.`. A start listed the worktrees and started at once in `.` when there
were none, otherwise it showed a list popup with *Project root* and the worktrees. `FavouriteBean` ignored the legacy
`projectPath` option.

## Options considered

### Option A — optional stored path under a new option name, popup always shown (chosen)

- **Pros:** one favourite still serves the project root and every worktree; external folders get a place in every
  start; a favourite can be pinned to a folder when the user wants that; old favourites keep asking.
- **Cons:** a project without worktrees now needs an extra click unless its favourites store `.`; two places can hold a
  path (the stored path and the recent folders).

### Option B — keep the automatic start in `.` when there is no worktree

- **Pros:** one click for the most common setup.
- **Cons:** the *External* section and the recent folders would never be reachable in such projects.
- **Rejected because:** the External section needs a place in every start. Storing `.` in the favourite now covers the
  one-click case explicitly. Revisit if the recent folders move somewhere else, for example into the favourites popup
  itself.

### Option C — a mandatory stored path (the old Option B)

- **Pros:** no popup at all; simplest model.
- **Cons:** the path goes stale with the worktree it names; worktrees are not offered at start.
- **Rejected because:** still the failure the previous record removed. An optional path plus a visible fallback keeps
  the benefit without making staleness the default.

### Option D — reuse the legacy `projectPath` option name

- **Pros:** no new option name; old values would come back without migration.
- **Cons:** the old values are exactly the stale worktree paths and the `.` that the earlier versions advised for
  global favourites.
- **Rejected because:** they would come back to life and silently skip the popup for favourites whose users never
  chose to store a path. The new option is `fixedProjectPath`, and the legacy one stays ignored and is never written.

## Decision

**Chosen: Option A.** It keeps the previous record's main gain, since nothing stored goes stale by default, and adds
the two missing paths: external folders and an explicit way to skip the question. Option B would win again if
external folders were offered elsewhere. Option D would only be safe after a migration that drops every legacy value.

Further decisions taken with it:

- **Recent external folders are global for the IDE and not roamed.** `RecentExternalFolders` lives in `options/hole.xml`
  (`RoamingType.LOCAL`) next to `HolePluginSettings`, because absolute folders are specific to a machine. Only the
  *External* section records folders. Starts from New Sandbox are not recorded, and that is deferred.
- **Missing folders stay listed** with *(not found)* and are never pruned automatically, because an unmounted volume
  may come back. Choosing one shows an error balloon and starts nothing.
- **Global favourites still roam** (`GlobalFavouritesService` default roaming) together with their stored path. An
  absolute path may not exist on another machine. Then the start shows a warning balloon and the location popup,
  because `SandboxSessionManager.launch` would otherwise fall back to the project root without a word. The path hint
  for *All projects* says so.
- **A stored path is kept as typed**: `~` is expanded at start, not at save, so a roamed favourite works under another
  home directory.

## Key technical details

- `model/Favourite` has a fourth component `projectPath` (`""` = choose at start); a three-argument constructor keeps
  existing call sites. The config's own path stays normalised to `.`.
- `storage/FavouriteBean.fixedProjectPath`: **never rename it to `projectPath`** (Option D). A `null` loads as `""`.
  When both options are present, the new one wins and the legacy one is not written back.
- `ui/FavouriteStarter.storedStartPath` (pure) resolves the stored path like `HoleSettingsLocator` and checks it is a
  directory on a pooled thread. A path starting with `~` is passed to Hole expanded, because Hole gets its arguments
  without a shell. Any other path is passed as stored, so `.` stays `.` in the command.
- The popup is a `createActionGroupPopup`, because only action popups offer titled separators, grey secondary text
  (`ActionUtil.SECONDARY_TEXT`) and inline buttons (`ActionUtil.INLINE_ACTIONS`, `ALWAYS_VISIBLE_INLINE_ACTION`)
  through public API. These keys are not internal in 2025.2, checked with `javap`; `ALLOW_ACTION_PERFORM_WHEN_HIDDEN`
  is internal and is not used. Row texts use `setText(text, false)` so `_` in folder and branch names is not a
  mnemonic. Clicking the inline X closes the popup like any action; it is re-opened through the caller's placement
  from the already computed locations, without a second git run.
- The folder chooser uses `FileChooserDescriptorFactory.singleDir()`; `createSingleFolderDescriptor()` is
  `@ApiStatus.Obsolete` in 2025.2.
- `storage/RecentExternalFolders` replaces its state list on every change, because the popup reads it on a pooled
  thread while the platform serialises the state. Entries that are not valid paths, for example in a hand-edited
  file, are skipped.
- `ui/SandboxForm.PathMode` (`REQUIRED` for New Sandbox, `OPTIONAL` for Edit Favourites) replaces the old
  `projectPathEditable`. In `OPTIONAL`, `getConfig()` returns the trimmed text as typed. The preview, the checks and
  the validation use the effective path: `.` when empty, otherwise with `~` expanded.

## Verification

- `FavouritesPersistenceTest`: the new option round-trips in both scopes; legacy `projectPath` is still ignored and
  loads with an empty path; `null` loads as `""`; with both options the new one wins and the legacy one is not written.
- `RecentExternalFoldersTest`: move to front, deduplication of normalised paths (`a/../b`), the cap of 10, remove,
  skipping invalid entries, replace-not-mutate, the XML round trip, and local storage in `hole.xml`.
- `StartLocationsTest`: *Project root* and *Open External Folder…* without worktrees (also against a real
  `git init`); recent folders in order; the missing flag; removal of a row. That a `_` in a row text is not
  parsed as a mnemonic has no test; it is left to a check by eye in `runIde`.
- `FavouriteStarterTest`: direct start for an existing path (`.`, relative, absolute, `~` expanded); `null`, which
  means ask, for a missing or invalid one.
- `SandboxFormTest`, `EditFavouritesDialogTest`, `NewSandboxDialogTest`: an optional blank path is valid and stays
  `""`; a non-blank path is validated; the hint for global favourites; the copy keeps the path; the *Save as
  Favourite* question.
- `./gradlew test` on Linux with the fake `hole` and `LC_ALL=C.UTF-8`: 493 tests, 0 failures, 5 skipped. The popup,
  the inline X and the folder chooser were not run in `runIde` by the implementer.

## Consequences & open follow-ups

- Every favourite without a stored path now asks where to start, also in projects without worktrees. Storing `.` is
  the way to skip it.
- **Recording external folders from New Sandbox** and suggesting recent folders in its *Project path* combo are
  deferred.
- **Sub-directory mapping is still deferred** (carried over): an IDE project on `repo/module` starts a worktree at its
  top level (`ui/StartLocations`).
- **No progress or cancel UI** while `git worktree list` runs (carried over; 10 s timeout,
  `git/WorktreeLister.TIMEOUT`). A hanging git still delays the popup silently.
- In `OPTIONAL` mode a relative stored path is validated against the current project. A global favourite whose
  relative path is invalid here blocks saving the dialog, and the field says why.

## Related work

- [2026-10-28-favourite-project-path-chosen-at-start](2026-10-28-favourite-project-path-chosen-at-start.md) is
  superseded. Its stale-path reasoning still holds and is why the path is optional, stored under a new name, and
  checked at start.

## Timeline

- **2026-12-01** accepted; implemented on `feat/header-staging-and-external-start`.
