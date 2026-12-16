---
title: A selection or files go to the agent as an @ reference typed into the tab's terminal, from an intention, the context menus, the diff viewer and the selection toolbar
date: 2026-12-16
updated: 2026-12-16 14:00
status: accepted
kind: feature
issues: []
prs: []
areas: [src/main/java/io/github/lukashornych/hole/idea/session, src/main/java/io/github/lukashornych/hole/idea/ui, src/main/resources/META-INF, src/test/resources/fake-hole]
supersedes: []
superseded-by: []
relates: [2026-11-11-plugin-interprets-osc52-clipboard-writes, 2026-12-14-builtin-agent-defaults-keep-file-links-in-the-ide, 2026-12-16-both-plugins-developed-together-through-the-twin-skill]
---

# A selection or files go to the agent as an @ reference typed into the tab's terminal

The plugin sends selected lines of an editor, or files and folders, to the agent of a running sandbox: the *Send to
Agent* dialog takes a note and types `@path:lines` (or `@path` per file) plus the note into the tab's terminal as one
bracketed paste followed by Enter. Entry points: the intention *Hole: Send Selection to Sandbox…*, the action *Send to
Hole…* in the editor, editor tab and Project view menus, in the diff editor and the Changes view, and a button in the
IDE's floating selection toolbar. The business behaviour is ported from the OpenIDEA plugin, where it shipped first;
the diff viewer, the Changes view and the toolbar button exist only here, because OpenIDEA cannot offer them.

## Why

Pointing the agent at code meant copying a path and line numbers by hand. The OpenIDEA plugin solved it first; the
parity ledger listed both features as `missing` here. The non-obvious constraints: no internal, experimental or
deprecated platform API on 2025.2 **and** 2026.3 (the IDE we develop against); the selection toolbar runs an action
update on every selection change, which the developer accepted only if provably cheap (a similar per-selection check
had been dropped in OpenIDEA as too expensive); and the shared specification text must stay identical in both plugins.

## Options considered

### Entry points

- **Chosen: intention + one action (`Hole.SendToHole`) in the menus, one dialog.**
- **Action only — rejected because** it drops `⌥↵`, which the developer chose in OpenIDEA (the context menu is "too far",
  `⌥↵` needs no free key).

### When the entries are offered

- **Chosen: the intention and the menu entries always (non-empty selection, local file); the toolbar button only while
  the project has a running agent tab.** The always-visible rule is the developer's platform-free preference recorded
  in OpenIDEA (an entry that is always there and cannot send beats one that comes and goes). The button is the
  deliberate exception: it appears unasked at every selection, also in projects that never start a sandbox.
- **Only while an agent runs, for everything — rejected because** of that preference; it would be cheap here and can be
  reopened by the developer.

### Floating selection toolbar button

- **Chosen: join, at run time, the group that exists** (`DynamicActionConfigurationCustomizer`):
  `Floating.CodeToolbar.Extensions` on 2026.3, `Floating.CodeToolbar` on 2025.2; Markdown's `Markdown.Toolbar.Floating`
  through a second customizer in the optional `hole-markdown.xml`, only when that group does not already reach
  `Extensions` (otherwise 2026.3 would show two buttons).
- **`<add-to-group group-id="Floating.CodeToolbar">` in XML — rejected because** on 2026.3 the JS/TS/HTML toolbar
  references `Extensions`, not `Floating.CodeToolbar`, so the button would be missing there.
- **`Extensions` in XML — rejected because** the group does not exist in 2025.2: a `PluginException` at every start.
  Raising `sinceBuild` would drop 2025.2.
- **An optional descriptor keyed on something present only in 2026.3 — rejected because** the key says nothing about
  the group and may be wrong for the builds in between.
- **Own `lang.floatingToolbar` beans for plain text and languages without a toolbar — rejected because**
  `FloatingToolbarLanguageBean` is `@ApiStatus.Experimental` (2025.2 and 2026.3) and it would put the IDE's full code
  toolbar into those languages for every user. Revisit only if the bean loses the annotation and can declare a toolbar
  of one group.
- **An own popup at the selection — rejected because** the platform base class is `@ApiStatus.Internal`, a hand-made
  hint needs selection/scroll/focus handling and puts plugin code on every selection change.
- **The editor-corner toolbar (`editorFloatingToolbarProvider`) — rejected because** it sits in the editor's corner,
  not at the selection.
- **A Hole setting to hide the button — declined by the developer:** the IDE's *Customize…* and its advanced settings
  are the switches.

### Delivery and refusals

- **Chosen: read jediterm's `BracketedPasteMode` of the tab's widget and write through its connector**
  (`NoteTyper`, one per widget, replaced on restart). The read path is clean in 2025.2 and 2026.3 bytecode.
- **Track `CSI ? 2004 h/l` in `HoleTtyConnector`'s output next to the OSC 52 parser — rejected because** it is a second
  state machine that must match jediterm on resets and the alternate screen; a divergence types into a program that
  did not ask. It is the fallback should the widget read ever be flagged.
- **Chosen: the dialog checks instance, state and paste mode at *Send* and keeps the note on a refusal; it waits for
  the write, *Note not confirmed* after 10 s.** OpenIDEA closes first and loses the note only because its delivery is
  asynchronous through a web page.
- **Chosen: OpenIDEA's limits (8,192 note, 100 references / 8 KiB, 4,096-byte path).** They come from OpenIDEA's 64 Ki
  PTY buffer, which pty4j does not have, but identical numbers keep the shared text unmarked and bound the blocking
  write.

### Diff viewer and Changes view

- **Chosen: the side whose document is the local file, in the side-by-side and the unified viewer
  (`UnifiedDiffViewer.transferLineFromOnesideStrict(Side, int)`), and the files of the Changes view
  (`ChangesViewPopupMenu`, optional `hole-vcs.xml` on `com.intellij.modules.vcs`). Revision sides show the entry
  disabled with the reason.**
- **Without the unified viewer — rejected because** the unified layout is a setting; an entry dead in one layout reads
  as a bug.
- **A revision side as the path plus a revision note — not built:** a new business rule OpenIDEA cannot have, the agent
  would read today's file as the old one, and it needs VCS classes.
- **`Side.RIGHT` or `DocumentContent.getHighlightFile()` as "the local side" — rejected because** the local file can be
  on either side, and `getHighlightFile()` of an old revision returns today's file.
- **A hard dependency on VCS — rejected because** in 2026.3 version control is a bundled plugin that can be disabled;
  Hole would be disabled with it.
- **Git log commit trees — not registered:** they list revisions.

### Placement

- **Chosen: the platform anchors the bundled Air plugin uses for *Add to Agent Context*** (`Copy.Paste.Special`,
  `CopyPaths`, `ProjectViewEditSource`); `last` in the diff menu and the Changes view.
- **`relative-to-action="AgentPrompt.AddToAgentContext"` — rejected because** that action belongs to Air (2026.3 only,
  can be disabled) and would tie Hole to another plugin's id.

### Not ported from OpenIDEA

Routing by the deepest open project and the "used last" window, the dialog opened by the tool window page, the
refusal after the dialog closed, `editor.read`, the hidden bulb in read-only documents, the 50 ms provider budget —
all OpenIDEA platform compromises, kept as `> **OpenIDEA:**` notes in its specification. Options OpenIDEA rejected for
reasons that hold everywhere (do not re-propose): Claude Code Channels, `codex queue` from the host, "insert only"
without Enter, mentions on one line separated by spaces.

## Key technical details

- Text and targets, Swing-free: `session/NoteReference`, `NoteText`, `NoteTargets`, `NoteOutcome`; they reproduce the
  OpenIDEA line maths, mentions, control-character cleaning and limits, so the same input types the same text.
- Entry points: `ui/SendSelectionIntention`, `ui/SendToHoleAction` (all places, one `update` with a branch per place),
  `ui/SendSource` (resolves what is sent), `ui/DiffLines`, `ui/SendToAgent` (limits, dialog),
  `ui/SendToAgentDialog`, `ui/NoteTyper`.
- Toolbar: `ui/SelectionToolbarGroups`, `ui/CodeToolbarCustomizer`, `ui/MarkdownToolbarCustomizer`. The customizer runs
  inside the `ActionManager` constructor: only the overloads that take the `ActionManager` may be used, never
  `ActionManager.getInstance()`.
- **Invariant — the toolbar branch of `update` stays in memory:** BGT; `project.getServiceIfCreated(...)`, never
  `getInstance`; `SandboxSessionManager.hasRunningAgent()` iterates without a copy; then `hasSelection()`, the
  document's file and `isInLocalFileSystem()`. No I/O, process, PSI, settings, path resolution or logging; the
  reference is built only in `actionPerformed`. `SendToHoleActionToolbarTest` pins it.
- Looks like a bug but is not: `SelectionToolbarGroups` matches the button by class as well as by id. On a dynamic
  unload the platform unregisters the plugin's actions before the customizers' `unregisterActions` runs, so the id is
  already gone.
- Optional descriptors hold group references only; no class of the main descriptor may use a VCS or Markdown class
  (`guidelines.md`).
- `DefaultActionGroup.containsAction` can miss a registered action whose stub is still in the group; compare child ids.
- Light-fixture files (`temp://`) count as local (`TempFileSystem` extends `LocalFileSystem`); tests use a
  `LightVirtualFile` for the non-local case.

## Verification

- Tests (fake `hole` with the new `FAKE_HOLE_BRACKETED_PASTE=1`, a real terminal widget in `NoteDeliveryTest`, a real
  `UnifiedDiffViewer` in `SendToHoleActionDiffTest`, the real `ActionManager` groups in `SelectionToolbarGroupsTest`):
  2025.2 — 730 tests, 7 skipped, 0 failed; 2026.3 (`-PplatformVersion=2026.3`) — 730 tests, 7 skipped, 2 failed, both
  the pre-existing temp-directory flake of `SettingsEntrySaverTest` / `SettingsDocumentsTest` (asynchronous VFS write
  after the test deleted its folder; fails on `dev` too).
- `verifyPlugin` against IC 2025.2 and IU 2025.3, 2026.1, 2026.2, 2026.3: *Compatible*; no finding names a class of
  this change (the reported deprecations predate it).
- Platform facts were checked in the bytecode and descriptors of IC-252 and IU-263 (`javap -v`), not in sources.
- Manual: the developer checked the feature in `runIde` (IntelliJ IDEA 2026.3) and asked for one change (the note area
  taller by default, the sandbox combo across the full width).

## Consequences & open follow-ups

- The button is missing where the IDE floats no toolbar (plain text, languages without a toolbar, diff editors,
  read-only files, Markdown code fences); the intention and the menus still work there.
- A project opened through a symbolic link gets absolute references in both plugins (Hole lists the real path, the IDE
  the linked one); noted in both specifications, not handled.
- Not verified in a running IDE: that the plugin's classloader may use the diff module on 2026.3 (declared
  `visibility="internal"`, loaded `embedded` like jediterm), disable/enable of the plugin without a restart, whether a
  disabled entry's description is visible anywhere, and the selection-lag check of a 20,000-line file.
- Existing deprecated API outside this change: `ComponentPanelBuilder` (`HoleSettingsConfigurable`),
  `ReadAction.compute` (`SettingsDocuments`).

## Related work

- OpenIDEA ADR `2026-12-10-selection-goes-to-the-agent-through-an-intention-and-the-pty.md` (openidea-hole-plugin) —
  the original design; its rejected options are not repeated here.
- [2026-11-11-plugin-interprets-osc52-clipboard-writes](2026-11-11-plugin-interprets-osc52-clipboard-writes.md) — the
  output tap the rejected `CSI ? 2004` tracker would have joined.
- [2026-12-14-builtin-agent-defaults-keep-file-links-in-the-ide](2026-12-14-builtin-agent-defaults-keep-file-links-in-the-ide.md)
  — the other side of the IDE ↔ agent link: file paths from the agent to the IDE.

## Timeline

- **2026-12-10** — shipped in the OpenIDEA plugin
- **2026-12-15** — analysis, plan and verification against IC-252 / IU-263
- **2026-12-16** — implemented in three reviewed stages; OpenIDEA specification aligned
