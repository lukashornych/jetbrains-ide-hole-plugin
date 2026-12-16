# Architecture

This page explains how the plugin is put together. *What* it does — every window, dialog and lifecycle rule — is in
the [specification](specification.md); this page links to it instead of repeating it. Class-level details live in
the Javadoc of the classes named here.

All packages below are under `io.github.lukashornych.hole.idea`.

## Principles

- **Hole is the only source of truth about sandboxes.** The plugin never reads Hole's internal files
  (`~/.hole/instances/…`), never computes settings file paths itself and never parses the human-readable output of
  `hole start` or `hole list`. Everything it knows comes from Hole's machine-readable CLI contract: `hole version`,
  `hole list --json`, `hole settings get|create` and `hole modify … --json`, all introduced or stabilised in
  **Hole 2.6.0**, the minimum supported version.
- **Day-to-day settings may be edited in the GUI; the files stay Hole's.** Hole has no CLI that writes a settings
  file, so the plugin reads and writes the content itself for a few curated, top-level, day-to-day settings, each with
  a narrow editor of its own: the Network window's saved entries (`network.allow` / `network.hostGatewayDomains`,
  `hole.SettingsEntries`) and the Libraries window (`libraries`, `hole.SettingsLibraries`). Hole still names the
  files (`hole settings get|create`), only that one key is changed, unknown keys and the rest of the document are kept,
  `profiles` is never touched, and the edit goes through the file's IDE document (`ui.settings.SettingsDocuments`), which
  is on disk when the edit returns (see [Threading](#threading)). There is
  no generic settings-content editor — see [the network ADR](../adr/2026-11-05-network-entries-saved-to-settings-by-the-plugin.md)
  and [the libraries ADR](../adr/2026-11-05-day-to-day-settings-editable-in-the-gui.md).
- **No intermediate shell.** Every process — `hole start` included — is started from an argument list, never from a
  shell string. `hole start` runs directly as the process of the tab's pty, so its exit is the signal that the
  sandbox is gone. The only shell the plugin starts is the environment reader below, and its output never reaches a
  parser or a tab.
- **The user's environment, not the IDE's.** Processes get the environment of the user's login-interactive shell,
  read by `process.ShellEnvironment` (`$SHELL -l -i -c '/usr/bin/env -0 > <temp dir>/env'`), and executables are
  resolved on its `PATH` by `process.ExecutableLocator`, because an IDE started from the macOS Dock has a different
  `PATH` than the user's shell, and Hole expands `$VAR` in settings from its own environment. Every start and restart
  reads it again (like a new terminal tab re-sources the rc files); a failed read starts nothing and asks *Retry /
  Cancel* instead of falling back. The short-lived CLI calls use the most recent successful read
  (`ShellEnvironment.latest()`), or the platform's snapshot when none has succeeded yet.
  - Not `EnvironmentUtil.getEnvironmentMap()`: the platform skips loading it when the IDE looks launched from a
    terminal (`SHLVL > 0`), falls back to the IDE's environment silently on a timeout or failing shell, and never
    refreshes it after IDE start.
  - Not running every command through the shell: rc-file output on stdout would corrupt the parsed CLI output, the
    poller would spawn a login shell every second, and for `hole start` the interactive shell would run in the tab's
    pty (tmux auto-attach, prompts) where a hanging rc file is indistinguishable from a hanging Hole.
  - The environment goes to a file the shell creates in an owner-only temporary directory (a pre-created file would
    fail under `noclobber`), so rc files may print anything; the shell gets
    `INTELLIJ_ENVIRONMENT_READER=true`, the platform's marker that rc files test to skip interactive things.
    `_`, `PWD`, `OLDPWD`, `SHLVL` and the marker are dropped. `csh`/`tcsh` get no `-l` (they reject it with `-c`).
    Not read on Windows (no tool window there).
- **Logic free of Swing.** State machines, models and texts are plain Java, so they are tested without a UI (see
  [testability](#testability)).

## Packages

| Package | Responsibility |
|---------|----------------|
| `process` | `CliRunner` runs short-lived, non-interactive commands with captured output and a timeout; `ExecutableLocator` resolves executables on the user's `PATH`; `ShellEnvironment` reads the user's shell environment. `CliRunner` is not used for `hole start`. |
| `hole` | One client per Hole command (`HoleListClient`, `HoleSettingsClient`, `HoleSettingsResolveClient`, `HoleModifyClient`) with its parser; `HoleExecutable` locates and probes `hole`; `HoleCommandBuilder` builds every argument list; `HolePaths` is the plugin's only copy of Hole's path rules (`internal/hostenv`); `InstanceIdGenerator`; `MetadataPoller`. |
| `agent` | Session tracking of Claude Code and Codex: `AgentKind` (folders, hook and resume arguments), `AgentHome` (the host folder of the sessions, from the resolved settings by Hole's mount rules), the session readers `ClaudeSessions` / `CodexSessions` (bounded, lenient reads of the agents' undocumented files), `AgentArgsConflict`. Depends on `hole` and `model` only. |
| `session` | The lifecycle of one sandbox (`SandboxSession`) and of all sandboxes of a project (`SandboxSessionManager`); the pty (`HoleTerminalRunner`, `HoleTtyConnector`); process-group signals (`ProcessSignaller`); image paste folders (`PasteDirectory`, `PasteStore`); session hook folders (`SessionHookFolder`) and the resume decision (`SessionTracking`, `ResumePolicy`, `ResumeDecision`); clipboard writes (`Osc52Parser`, `ClipboardSink`); the text and the targets of a note to the agent (`NoteReference`, `NoteText`, `NoteTargets`, `NoteOutcome`). |
| `storage` | `PersistentStateComponent` services: plugin settings, favourites of both scopes and the recent external folders (`RecentExternalFolders`). Null handling of persisted state lives here. |
| `ui` | Tool window, sandbox tabs and their header, New Sandbox / Edit Favourites dialogs with the shared `SandboxForm`, favourite starts (`FavouriteStarter`: the stored project path, or a location popup — an action group popup for its titled separators, grey paths and inline X — with the project root, git worktrees and external folders from `StartLocations`), settings page, notifications, terminal path links and image paste key handling; sending to the agent: the intention `SendSelectionIntention`, the action `SendToHoleAction` with its resolver `SendSource` and the diff part `DiffLines`, the floating selection toolbar's groups (`SelectionToolbarGroups`, `CodeToolbarCustomizer`, `MarkdownToolbarCustomizer`), the dialog (`SendToAgent`, `SendToAgentModel`, `SendToAgentDialog`) and `NoteTyper`. |
| `ui/settings` | `SettingsDocuments` reads and changes a sandbox's settings files through their IDE documents (`hole settings get\|create` names them) for the Network and Libraries windows, and `ProfileSources` resolves the sandbox's merged settings for the entries of its profile; a leaf package, so `ui`, `ui/network` and `ui/library` depend on it without a cycle. |
| `ui/network` | The runtime Network window over `hole modify`; `SettingsEntrySaver` reads and changes its entries in the settings files (`hole.SettingsEntries` edits the JSON). |
| `ui/library` | The Libraries window: `LibraryFiles` reads both settings files as Hole merges them and adds, changes or removes a library (`hole.SettingsLibraries` edits the JSON); `LibraryTableModel` builds the rows (sources, *restart to apply* marks against the per-instance snapshot the tab keeps, duplicate warnings). |
| `model`, `git` | Immutable value records (`SandboxConfig`, `Favourite`, `InstanceInfo`, …) and `git worktree list --porcelain` parsing, incl. whether a directory lies in a linked worktree (shown in the sandbox header). |

Dependencies point downwards: `ui` → `session` → `hole` → `process`; `model` is used everywhere and depends on
nothing. `session` holds no Swing code — it talks to the tool window through the `SessionView` and
`StartFailureNotifier` interfaces (the IDE implementations, `HoleToolWindowView` and `HoleNotifications`, live in
`ui`).

Services are light services (`@Service`), obtained through their static `getInstance()` methods:
`HoleExecutable`, `ShellEnvironment`, `MetadataPoller`, `HolePluginSettings` and `GlobalFavouritesService` at application level,
`SandboxSessionManager` and `ProjectFavouritesService` at project level. `plugin.xml` registers the tool window, the
notification group, the settings page, the intention *Hole: Send Selection to Sandbox…* and the action
`Hole.SendToHole` (*Send to Hole…*) in the editor, editor tab, Project view and diff editor menus. The optional
descriptor `hole-vcs.xml` (loaded with `com.intellij.modules.vcs`: part of the core in 2025.2, the bundled, disableable
*Version Control* plugin in 2026.3) adds the same action to `ChangesViewPopupMenu`; it holds only that group
reference, no class.
The action is also the button of the IDE's floating selection toolbars: `CodeToolbarCustomizer` (a
`dynamicActionConfigurationCustomizer` in `plugin.xml`) joins `Floating.CodeToolbar.Extensions` when it exists
(2026.3; every code toolbar includes it), else `Floating.CodeToolbar` (2025.2); `MarkdownToolbarCustomizer`, registered
by the optional `hole-markdown.xml` (loaded with `org.intellij.plugins.markdown`), joins `Markdown.Toolbar.Floating`
only when that group does not already include `Extensions` (2026.3 does), so Markdown shows one button. The logic is
in `SelectionToolbarGroups`; no descriptor names a floating toolbar group.

## Locating and probing Hole

`HoleExecutable` finds `hole` in this order: the path from *Settings › Tools › Hole* (used exclusively when set, so
a typo is reported instead of silently using another binary), `hole` on the user's `PATH`, `~/.local/bin/hole`
(Hole's install location). It then runs `hole version` once and parses it with `HoleVersion` into a
`HoleCapability`: supported, too old (starting is disabled with a notice to run `hole update`), missing, or unknown
(starting stays possible and Hole reports its own error in the tab). Every start and restart asks for the
capability; a positive result is cached per executable path and modification time **together with the version**, so
`hole update` or a changed setting triggers a new probe, and negative results are not cached at all. The capability
carries the version: `supportsResolve()` (Hole 2.8.0, or a development build) gates every consumer of
`hole settings resolve`; a failed `resolve` is never interpreted, because an older Hole fails it with the exit code of
invalid settings. `supportsEnv()` (Hole 2.9.0, or a development build) gates `hole start --env`, which an older Hole
rejects as an unknown option.

## Resolved settings in the start flow

`SandboxSessionManager.startInBackground` / `restartInBackground` run: shell environment → probe → (with
`supportsResolve()`) `hole settings resolve` through the `TrackingServices.SettingsResolver` seam, with a `CliRunner`
built on **the environment of this start** → session tracking and the builtin agent variables
(`HoleCommandBuilder.builtinEnvironment`, kept in `SandboxSession.Launch.agentEnvironment` for every attempt of the
launch) → spawn. A failed resolve tells the user through
`StartFailureNotifier.resolveFailed` and starts nothing (a restart leaves the running sandbox alone). The printed
document (`model/ResolvedSettings`) can hold literal secrets: it is never logged, its `toString` prints no content,
the client returns a fixed message instead of Gson's (which quotes content), and Hole's stderr reaches only the
balloon. `ResolvedSettings` holds values as written and applies Hole's defaults in its accessors; `HolePaths` expands
them. The launch does not keep the document: `SandboxSession.Launch` gets only the derived `SessionTracking` (agent,
host folder of the sessions, resume policy), present only when tracking is active.

Session tracking for a start (`trackingForStart`): `AgentKind.of(spec)` → not a debug shell → `AgentHome.find`
(the project's real path, like Hole's `EvalSymlinks`) → the consent (`TrackingServices.Preferences`, asked once
through the `ConsentAsker` seam) → `AgentArgsConflict` → the sessions (`AgentSessions.list`) → the `SessionChooser`
seam when there are some. Both questions are blocking seams because the manager's UI executor runs
`invokeLater(…, ModalityState.any())`, which is not fit for a modal dialog: the IDE implementations
(`ui/SessionTrackingDialogs`) show the consent dialog with `invokeAndWait` in the default modality. The session
question is a `TrackingServices.SessionQuestion` the manager opens **before the environment read** when it will
probably be asked (`openEarly`: consent given, no debug shell, `resolveLikely` — the last probe, never a new one), then
`offer`s the sessions — an empty list when there is nothing to offer, so the open popup says *No sessions found*
and waits instead of vanishing —, `await`s the answer, and `dismiss`es it on every error path (the outer `finally`
guarantees it). A choice made while loading is read with `answered()`: *New Session* skips
the listing, *Cancel* starts nothing. The IDE implementation (`ui/SessionPopupQuestion`) is a non-modal list popup;
because a list popup's items are fixed, `offer` replaces it by a new one at the same screen point, and closes caused
by the replacement or `dismiss` are no answer. `SessionPopupStep` answers in `onChosen` itself, not in a final step,
which would run after the close had answered *Cancel*. The manager re-checks `disposing` after each wait. A restart never asks and uses `ResumePolicy.CONTINUE`.

The other consumers resolve on their own, off the EDT: `FormChecks` (the Docker-in-Docker hint, debounced) and
`ProfileSources` (Network and Libraries windows, fresh on every load, with the sandbox's environment).

## Sandbox session

`SandboxSession` owns one `hole start` process, its lifecycle state, the metadata Hole reports and the title the
agent sets. Its states (`SessionState`):

```
STARTING --(Hole reports running)--> RUNNING
STARTING|RUNNING --(Hole reports stopping, or the plugin sends SIGINT)--> STOPPING
process exit: stop requested by the plugin, or exit code 0 --> CLOSED  (the tab is removed)
              otherwise                                     --> EXITED  (the tab stays: "Exited with code N")
EXITED --(Close)--> CLOSED
RUNNING --(restart: SIGINT)--> STOPPING --(process exit, new process)--> STARTING  (same tab, new instance ID)
EXITED  --(restart)--> STOPPING ("Restarting", while spawning) --> STARTING        (same tab, new instance ID)
                       spawn failure --> EXITED (old exit code); close request --> CLOSED
```

Whether a tab closes depends only on *who asked for the stop* and on the exit code — never on Hole's `stopping`
status, which can be missed between two polls.

- **Instance ID.** The plugin generates the 6-character ID itself and passes it with `--instance-id`, so the tab
  knows it before Hole reports anything. When Hole rejects the ID (in use, or leftovers of an abandoned sandbox), the
  session starts once more with a new ID in the same tab. `HoleTtyConnector` sees what the terminal reads only to
  recognise that one error and to find clipboard writes (below).
- **Restart** replaces a running sandbox in the same tab: SIGINT like a close, and when the process has exited a new
  `hole start` with a new instance ID and a fresh probe. The terminal widget is replaced. An EXITED sandbox is
  restarted by `SandboxSession.relaunch`: it switches to STOPPING with a pending restart **under the same lock that
  checks EXITED**, then runs the second half of a restart (`restartExited`). Leaving it EXITED during the spawn would
  break two things: a Close in EXITED goes straight to CLOSED without `closeRequested`, so the spawned process would
  revive a closed tab; and a second Restart would spawn a second `hole start` and orphan one of them.
- **Session tracking.** Every attempt (start, duplicate-ID retry, restart) of a tracked launch gets its own
  `SessionHookFolder` (`~/.hole/idea-session/<instance ID>`, mounted `:rw` next to the paste folder; modes set
  explicitly because Hole mirrors the UID on Linux only), with the agent's hook arguments and, when resuming, the
  resume arguments after the user's agent arguments. The resume ID is decided **at the spawn** (`ResumeDecision`),
  not when the restart is requested, because `restartInBackground` builds the next launch while the old process still
  runs. `processExited` reads the exited attempt's last hook event (falling back to the session it resumed, because
  Codex reports a resumed session only with the first prompt) and only then deletes the folder; the relaunch of an
  EXITED tab uses that value long after the folder is gone. An attempt that resumed and ended EXITED by itself before its hook reported
  anything marks `resumeFailed`, so the next restart starts a new session; exits the plugin caused (close, restart, SIGINT) and the
  duplicate-ID retry never count. The events file is writable by the sandbox: only its last 64 KiB are read, and only
  a UUID reaches the agent's arguments, and only when its transcript is a conversation of this project.
- **Staged pill changes** belong to the tab (`SandboxTabPanel`, an immutable `StagedChanges`), not to the session:
  they are UI intent for the next start. Every restart from the tab passes `staged.apply(config)` to
  `SandboxSessionManager.restart`. The staging is not cleared there, because the restart completes later off the EDT
  and may be refused (`false`) or retried after an environment failure; instead `reconnect()` (a new process was
  installed) drops the entries the new `launch().config()` already has.
- **Thread safety.** `SandboxSession` is thread-safe; its listeners are called on whichever thread caused the change
  (process reaper, poller, terminal emulator) and must switch to the EDT themselves.

`SandboxSessionManager` owns the sessions of one project: it starts them (probe and spawn on a background thread),
keeps the tab selection history (`TabHistory`) so that closing a tab selects the previously selected one, and stops
every sandbox when the project closes (SIGINT, without waiting).

### Stopping: signals to the process group

Hole's contract for stopping a sandbox from another program
([Hole README, "Stopping a sandbox from another program"](https://github.com/lukashornych/hole#stopping-a-sandbox-from-another-program))
is a signal to the **process group** of `hole start`, as a terminal's Ctrl-C does. pty4j starts `hole` as the
leader of a new session and process group, so `ProcessSignaller` sends `kill(-pid, SIGINT)`. Signalling only the
`hole` process would also tear the sandbox down, but during an image build or a container start it would wait for
that step to finish, which can take minutes.

The plugin never signals the process *tree* (that would also hit Hole's teardown watchdog, which runs in its own
session) and never writes Ctrl-C (`0x03`) to the pty. Force Stop, offered after 30 seconds, sends SIGKILL to the
group; Hole's watchdog survives it and finishes the teardown in the background.

### Terminal

`SandboxTabPanel` attaches a plain `JBTerminalWidget` to the already running process through `HoleTtyConnector`
(a jediterm `ProcessTtyConnector`). Two platform choices matter here:

- not the Terminal plugin's `ShellTerminalWidget`, whose shell-command tracking can consume Enter and refreshes the
  VFS after every Enter;
- not IntelliJ's `PtyProcessTtyConnector`, whose constructor changed between IDE versions, so a plugin compiled
  against one does not run on the other.

The agent's OSC 0/2 title is read through jediterm's title listener. File paths in the output are linked by
`SandboxPathFilter`, because the Terminal plugin hands its own path filter only to its reworked terminal. jediterm
joins only soft-wrapped lines before filtering, so paths that the agent wraps itself (lines and table cells, see the
[specification](specification.md#file-path-links)) are joined by state kept in the filter: a fragment that ends a
line or cell at its edge, consumed by the first token of a following line or cell. The platform's
`JediTermHyperlinkFilterAdapter` runs the filters of one widget sequentially, in output order (one coroutine,
parallelism 1); the filter relies on that undocumented order, and a reordering only loses a link, because a join is
linked only when the joined file exists. The terminal width comes from the widget's text buffer.
`ImagePasteHandler` is installed as a pre-key handler of the terminal panel and turns a paste key with an image on
the clipboard into a PNG in the sandbox's paste folder plus a bracketed paste of its container path (details in the
[specification](specification.md#image-paste)). `EscapeKeyHandler`, another pre-key handler, writes a plain `Escape`
to the pty and consumes it: otherwise the platform's internal `TerminalEscapeKeyListener`, which runs after the
pre-key handlers, moves the focus to the editor in every tool window but Terminal while the program draws in the main
screen buffer (as Claude Code does).

**Notes to the agent.** *Hole: Send Selection to Sandbox…* and *Send to Hole…* both end in `SendToAgent.open`, which
checks the limits and opens the dialog with `NoteTargets.of(manager.sessions())`; `SendSource` decides what the action
sends from its place (the editor's **document** file, never `VIRTUAL_FILE`) for `update` and `actionPerformed` alike.
An editor whose document is not a local file goes to `DiffLines` when the context has a `DiffDataKeys.DIFF_VIEWER`:
a `UnifiedDiffViewer` with a local content sends that file, its selected merged lines mapped with
`transferLineFromOnesideStrict(Side, int)` (removed lines skipped; none left → a balloon); any other diff editor is a
revision — the entry is disabled with the reason as its description, never today's file from
`DocumentContent.getHighlightFile()`. A local side of a side-by-side viewer needs no diff code: its editor's document is
the file's own. The selection and the mapping are read only in `actionPerformed`.
*Send* goes `SandboxSessionManager.sendNote` (refuses a session that is gone, not a running agent, or runs another
instance than the dialog listed) → `SessionView.type` → the tab → `NoteTyper`, bound to the tab's current widget and
replaced with it on a restart. `NoteTyper` reads jediterm's `BracketedPasteMode` and **refuses** without it instead of
typing plain like the image paste: a note's line breaks would arrive as Enter keys. It writes through the widget's
connector, never `getTerminalStarter()` (deprecated). The note, the paths and the message are never logged.

jediterm has no OSC 52, so clipboard writes are found in the output tap: every `SandboxSession` attempt (one `hole
start` process) owns an `Osc52Parser`, a streaming state machine that survives a sequence split across reads, skips
other OSCs without buffering them and stops buffering at the limit. A new process (retry, restart) gets a fresh
parser, so a half-read sequence of the old one cannot leak into it; a pane move keeps the widget and its connector,
so the stream into the parser stays continuous. Found writes go to the `ClipboardSink` of `SessionServices` (in the IDE: `CopyPasteManager` and the status bar on
the EDT in any modality; tests capture them). The sequence still reaches jediterm, which drops it. The copied text
is never logged; debug logs carry the instance ID and the length only. Behaviour:
[specification](specification.md#copy-to-the-clipboard).

### Tool window and panes

`HoleToolWindowView` is the `SessionView` of the tool window: one `Content` per session, closing vetoed in
`contentRemoveQuery` and turned into a stop request. The factory opts in to the platform's tab drag and drop and
split (`HoleToolWindowFactory.allowTabSplitting`, see below), so the
window may hold **several content managers**: a split creates a nested `ContentManager` per pane, moves the tabs
into them, and the root manager (`toolWindow.getContentManager()`) keeps no content of its own — it only delegates
`addContent` and `setSelectedContent`, rejects `removeContent` of a tab in a pane, and fires events only for its own
contents. Consequences:

- **One listener per tab** (`SandboxContentListener`), not one on the root: it joins whatever manager its content is
  in and follows it through the content's `"contentManager"` property change (the pattern of the platform's
  `BaseContentCloseListener`; there is no public API to enumerate panes or hear about new ones).
- **Moves are not closes.** Split, unsplit and drag move a tab by `removeContent` on the source and `addContent` on
  the target with `Content.TEMPORARY_REMOVED_KEY` set; the listener ignores the remove query, the removal and the
  selection while it is set. A move also makes the source pane select a neighbour, so selections are not reported
  to `SandboxSessionManager` (`TabHistory`) while any tab is between two managers.
- **Every call goes to the tab's own manager** (`content.getManager()`). While the user drags a tab it belongs to no
  manager (and from drag start, which marks it moving at once but removes it from its manager only in a later event,
  it must not be removed either): `select` is skipped, and `remove` is remembered and done after the drop (`invokeLater`, because the drop
  still marks the content as moving).
- **Selection stays global.** `TabHistory` spans all panes; `select` reports the selection itself when the tab is
  already the selected one of its pane (no event fires then), and `remove` keeps the selection the manager chose
  when the pane selects a neighbour of the removed tab, or an unsplit after the pane's last tab selects the first
  tab moved back (re-selected without focus).
- **Placement of a new tab.** The tab action's data context names neither the pane's content manager nor its tab
  label (the action toolbar's target is the pane's header, a sibling of the content component that provides them),
  so `+` calls `HoleToolWindowView.rememberClickedPane` first: it walks up the Swing hierarchy from the
  clicked button to the nearest ancestor that holds a sandbox tab (the pane's cell), no further than the ancestor
  that holds the root content component (on the start page it finds no sandbox tab), and remembers that tab's manager (weakly, in the
  project's user data, used by the next new tab, checked for disposal because an unsplit disposes pane managers).
  Fallbacks: the pane of the selected session, then the root manager.
- **Start page.** While there is no sandbox tab, the root manager holds one more content: the start page
  (`HoleEmptyState` / `StartPage`), without a title, not closeable and no sandbox (no listener, not in the view's
  maps). `HoleToolWindowView` takes it out (without disposal) right after it adds the first tab and puts it back into the
  root once its own map of tabs is empty again, decided from that map, never from a manager's content count, and
  later (`invokeLater`), because the last removal may be part of an unsplit still moving tabs. The page leaves
  only after the first tab was added: the platform hides a tool window with `canCloseContents` whose root manager
  runs empty while its empty text is the default one. For the moment between the last tab and the page's return,
  the empty text is set to *No sandboxes are running* (`HoleToolWindowFactory.keepShownWhenEmpty`), which also
  keeps the window shown.

**Opt-in per IDE version.** 2025.2 knows only the `ToolWindowContentUi.ALLOW_DND_FOR_TABS` client property (as the
Run tool window used it); 2025.3 deprecates it; from 2026.1 splitting is enabled only by
`ToolWindow.setTabsSplittingAllowed(true)`, which is `@ApiStatus.Experimental` and absent in 2025.2. The factory does
both, the second reflectively, in one method marked `@ApiStatus.Experimental` — the project's only deliberate use of
a deprecated and an experimental API ([guidelines](guidelines.md#platform-api)). `verifyPlugin` reports the
deprecated key on 2025.3+. The reasoning is recorded in
[the ADR](../adr/2026-11-05-tool-window-panes-use-the-platform-split.md).

## Metadata polling

`MetadataPoller` is **one loop for all sessions of all projects**: each round runs one unfiltered
`hole list --json --no-gc` and fans the result out by instance ID, because every `hole list` asks the container
engine. It polls every second while any subscribed instance has not been seen yet or is `starting`, every
10 seconds otherwise, and only while there are subscribers. `--no-gc` keeps the polls from running Hole's cleanup of
dead sandboxes; Hole still cleans up on every `hole start`.

`HoleListParser` and `HoleModifyParser` read leniently: unknown fields are ignored and missing ones get defaults, so a
newer Hole does not break the plugin.

## Persistence

| What | Where | Service |
|------|-------|---------|
| Plugin settings (path of `hole`, session tracking consent per agent — `null` until asked —, the dismissed older-Hole notice) | `options/hole.xml` in the IDE configuration, not roamed by Settings Sync (machine-specific) | `HolePluginSettings` |
| Recent external folders of the location popup | `options/hole.xml` as well (component `HoleRecentExternalFolders`), not roamed | `RecentExternalFolders` |
| Favourites of *All projects* | `options/holeFavourites.xml` in the IDE configuration | `GlobalFavouritesService` |
| Favourites of *This project* | `.idea/hole.xml`, shareable through version control | `ProjectFavouritesService` |

Persisted beans (`FavouriteBean`, `FavouritesState`) are mutable with no-arg constructors, as the XML serializer
requires, and convert to and from the immutable `model` records. A favourite's config always holds `.` (`Favourite`
normalises it); its optional own project path is the separate component `Favourite.projectPath`, stored as
`fixedProjectPath`. The `projectPath` option written by versions before 2026-10-28 is ignored on load and must never
be reused (see the [ADR](../adr/2026-12-01-favourite-may-store-a-project-path.md)). `RecentExternalFolders` replaces
its state list on every change instead of mutating it, because the popup reads it on a pooled thread while the
platform serialises the state on its own. Saving
favourites publishes `FavouritesListener` on the application message bus, because favourites of *All projects* change
the empty state of every open project.

## Threading

- Everything that runs a process or touches the file system runs off the EDT: `executeOnPooledThread`, or a
  pooled-thread `Alarm` for debounced form checks (`SandboxForm`). Results are applied on the EDT with
  `invokeLater` (with `ModalityState.any()` where a modal dialog is open).
- The CLI clients are blocking by design and say so in their Javadoc ("call off the EDT").
- **A saved file is on disk before `hole` runs.** From IntelliJ IDEA 2026.2 the IDE writes a saved file to disk later,
  on a background writer (`AsyncableLocalFileSystemImpl`, internal); `hole` reads the files on disk, so it could read
  the old settings file right after a save (the Network window's and the Libraries window's `hole settings resolve`
  after an edit, a restart). `SettingsDocuments.write` therefore follows `saveDocument` with a synchronous
  `VirtualFile.refresh(false, false)` on the EDT: in these IDEs a synchronous refresh first writes everything still
  queued (an explicit flush in the refresh, not a contract of the API), and it is public API in every supported IDE;
  the platform's own flush (`AsyncableFileSystem`, `PersistentFSImpl.flushPendingUpdates`) is internal. 2025.2 writes
  at once; the refresh then finds nothing to do. Any other file the plugin writes and then hands to `hole` follows the
  same rule.
- **A save that did not reach the disk is a failure.** A queued write that fails later (e.g. a read-only file the IDE
  still takes for writable) is only logged by the IDE, and the document counts as saved. `SettingsDocuments.edit`
  therefore reads the file back off the EDT and compares it with the saved text (line separators and a byte order
  mark aside); a difference is returned as the reason (*… could not be saved to disk*), which the windows show like
  any other failed save. 2025.2 reports such a save itself as well.
- `ShellEnvironment.read()` blocks for the shell (at most 10 s; concurrent callers share one run), and `latest()`
  blocks until the first read ended, so `CliRunner.SHELL_ENVIRONMENT` must not be read on the EDT either. A start's
  read slower than 1 s shows a cancellable background progress (`readShowingProgress`).
- View calls of `SandboxSessionManager` and its session list are confined to its UI executor (the EDT in the IDE).
- A note is written on a pooled thread, because a pty write blocks while the program does not read. The writes of one
  widget are chained on one future (`NoteTyper`), so each Enter — 50 ms after its paste, and only while the same
  instance runs — stays behind its paste and two notes keep their order. The modal dialog gets the answer back with
  `invokeLater(…, ModalityState.any())`; with the default modality it would wait until the dialog closed. A javax
  `Timer` turns a send still unanswered after 10 s into *Note not confirmed*.
- **The cost rule of an action in an always-updated toolbar.** `SendToHoleAction.update` in the floating selection
  toolbar (`EDITOR_FLOATING_TOOLBAR`) runs for every selection and while the toolbar is shown, on a background
  thread. It reads memory only, cheapest first, and hides at the first "no": the OS flag and the project;
  `project.getServiceIfCreated(SandboxSessionManager.class)` (never `getInstance`, which would create the manager in
  every project where text is selected); `SandboxSessionManager.hasRunningAgent()`, which iterates the copy-on-write
  list without a copy or a snapshot; the editor's `hasSelection()`; the document's file and `isInLocalFileSystem()`.
  No resolver, path, `toNioPath`, disk access, `hole` command, PSI, settings, log line, cache or listener; the
  reference is built in `actionPerformed`. A future action in such a toolbar follows the same rule.

## Testability

The UI is split into a Swing-free model and a thin Swing part, so the logic is tested with plain JUnit:

| Model (tested without UI) | Swing part |
|---------------------------|------------|
| `SandboxSession`, `SessionState` | `SandboxTabPanel` |
| `HeaderModel`, `StagedChanges` | `SandboxHeaderPanel`, `SandboxTabPanel` |
| `EmptyStateModel` | `StartPage` (wired by `HoleEmptyState`) |
| `SessionPresentation` (tab texts) | `HoleToolWindowView` |
| `SandboxFormValidator`, `FormChecks` | `SandboxForm` |
| `StartLocations`, `FavouriteStarter.storedStartPath`, `RecentExternalFolders` list logic | `FavouriteStarter` |
| `SettingsFileResolver` (question as a callback) | `SettingsFileOpener`, `SettingsFileLinks` |
| `BlockedSuggestions` | `NetworkDialog`, `EntryInputDialog` |
| `SettingsEntries` (settings JSON edit) | `SettingsEntrySaver` (IDE document) |
| `SettingsLibraries` (settings JSON edit, Hole's merge per literal key) | `LibraryFiles`, `ui/settings/SettingsDocuments` (IDE document) |
| `LibraryTableModel` rows, `LibrariesDialog.removeQuestion` / `hint` | `LibrariesDialog`, `LibraryInputDialog` |
| `NoteText`, `NoteTargets`, `SendToAgentModel` (texts, sandbox choice, pending / refused / not confirmed / closed), `SendSource` (what is sent from where), `DiffLines.map` (unified diff lines → lines of the file on the disk), `SelectionToolbarGroups` (which toolbar groups are joined, on stand-in groups) | `SendToAgentDialog`, `SendToHoleAction`, `SendSelectionIntention`, `CodeToolbarCustomizer`, `MarkdownToolbarCustomizer` |
| `SessionTrackingConsent` (when to ask, texts), `AgentSessionListModel` (rows), `SessionPopupStep` (items, answer) | `SessionTrackingConsentDialog`, `SessionPopupQuestion`, `HoleSettingsConfigurable` |

`SessionServices` bundles what a session needs from outside (pty runner, signaller, metadata source, ID generator,
clock, paste folders, clipboard sink, session hook folders), so tests pass the real implementations running against
the fake `hole` script. `TrackingServices` bundles the manager's resolver, the stored consent and the two dialog seams,
so manager tests script the user's answers. See
[development](development.md#tests).
