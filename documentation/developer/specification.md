# Specification

A JetBrains IDE (mainly IntelliJ IDEA) plugin for managing [Hole](https://github.com/lukashornych/hole) sandboxes.
The plugin provides a convenient way to create, manage, and switch between sandboxes directly from within the IDE. It is a
more convenient alternative to launching Hole manually in the built-in Terminal tool window.

> **IntelliJ:** the [OpenIDEA plugin](https://github.com/lukashornych/openidea-hole-plugin) implements the same
> behaviour; its specification follows this one chapter by chapter. Everything not marked is shared behaviour. A
> paragraph that holds only for this plugin is followed by a note like this one; what one plugin has and the other
> does not, and why, is listed in [parity](parity.md).

This document is the source of truth for the plugin's behaviour; every behaviour change updates it in the same change.
How the behaviour is implemented is described in [architecture](architecture.md).

Related documents:

- [Hole README](https://github.com/lukashornych/hole#readme) – the Hole CLI contract the plugin relies on, in particular
  `--instance-id`, the [machine-readable list](https://github.com/lukashornych/hole#machine-readable-list)
  (`hole list --json`), [stopping a sandbox from another program](https://github.com/lukashornych/hole#stopping-a-sandbox-from-another-program)
  and `hole modify` (all in Hole 2.6.0, the minimum version the plugin supports), and the
  [machine-readable settings](https://github.com/lukashornych/hole#machine-readable-settings)
  (`hole settings resolve`, Hole 2.8.0, used when available).

## GUI

### Hole tool window

The plugin adds a bottom tool window named **Hole**, similar to the built-in Terminal tool window, with a tabbed view.
Each tab is a single running sandbox.

**Tab title** is `agent[:profile] · <agent title>`, where *agent title* is the terminal title the agent sets through the
OSC 0/2 escape sequence (for example Claude Code's `✳ Fix EntityIndexTest`). Until the agent sets a title, or for
agents that never set one, the project folder name is shown instead (plain text). Each tab also shows:

- a status dot: amber = starting, green = running, red = stopping,
- a bug icon when the sandbox runs in debug shell mode,
- a tooltip with the instance ID and the absolute project path.

**Tab action** at the end of the tab strip: `+` (*New Sandbox or Favourite*) opens the favourites popup underneath
it with:

- *New Sandbox…* (opens the **New Sandbox** dialog),
- favourites grouped into *This project* and *All projects* (a labelled separator each), each with its agent (`agent`
  or `agent:profile`) in grey; clicking a favourite starts it (see [Starting a favourite](#starting-a-favourite)),
  **Shift+click** (or Shift+Enter) starts it in debug shell mode; the popup shows this hint,
- *Edit Favourites…* (below a separator when there are favourites).

**Panes.** The tool window can be split into panes that show sandbox tabs side by side, using the IDE's own tool
window split: *Split Right* / *Split Down* / *Unsplit* in the tab context menu (*Split* only for a pane with more than
one tab), or dragging a tab to an edge of the window or between the tabs of another pane. Panes can be nested. A pane
holds whole, already running sandboxes; moving a tab does not touch its sandbox (no stop, no restart, the terminal
keeps its session). Every pane has its own `+`. Everything in this document applies to a tab in any pane:
closing it stops the sandbox, an exited tab stays with *Exited with code N*, restart, the Docker pill and the Network
window work as in an unsplit window. A pane whose last tab closes disappears (the IDE unsplits it). A sandbox that ends while its tab is being dragged closes
its tab once the tab is dropped. The split is not
kept after an IDE restart (sandboxes are not either). In IntelliJ 2025.2 and 2025.3 the IDE registry key
`ide.allow.split.and.reorder.in.tool.window` turns the split and tab drag and drop off for all tool windows.

**Where a new sandbox opens:** in the pane whose `+` was clicked (also when the start goes through the
New Sandbox dialog, a favourite or the location popup opened from it); otherwise in the pane of the most recently
selected sandbox tab; otherwise in the first (left or top) pane. "Selected" means selecting a tab: clicking into the
terminal of a pane whose tab is already selected does not count.

**Selection after a close** is across panes: when a tab closes, the previously selected sandbox tab is selected again,
in whichever pane it is, and the pane that lost the tab shows its neighbour. Moving tabs between panes does not change
which tab counts as previously selected.

When no sandbox is running, the tool window shows an empty state laid out as a page, aligned top left: *No sandboxes are
running* in grey, **New Sandbox…** (in the style of a default button) and **Edit Favourites…** as buttons, and below
them the favourites in a framed list like the favourites popup's: a titled separator *This project* / *All projects*
starts each group, each favourite has its agent in grey (`claude`), and the grey hint *Shift+click starts in Debug
Shell* is the list's footer. Clicking a favourite starts it in agent mode (see [Starting a
favourite](#starting-a-favourite)), **Shift+click** starts it in debug shell mode (Shift must still be held when the
mouse button is released); the row under the pointer is highlighted. At most **5** favourites are listed (project ones
first), because a bottom tool window is short; when there are more, *More…* is the list's last row and opens the
favourites popup under it. The page scrolls when the window is lower than the page. When Hole cannot start (missing or
too old), the favourites are grey and do nothing, the reason follows the list, and there is no hint. Without favourites
there is no list. The empty state follows saved favourites at once.

> **IntelliJ:** the tool window header already reads *Hole*, so the page has no title of its own. The page is the
> window's only (untitled, not closeable) tab while no sandbox runs; it gives way to the first sandbox tab and comes
> back after the last one is closed. *New Sandbox…* has the focus when the page is shown; in the list, **Enter** /
> **Shift+Enter** start the selected favourite from the keyboard.

### Starting a favourite

A favourite may store a **project path** (see [Edit Favourites dialog](#edit-favourites-dialog)). When it does, the
favourite starts there at once: a relative path against the IDE project root (`.` is the root itself), `~` against
the home directory of the user's shell; no git listing and no popup. When the stored path is not a directory on this
machine (e.g. a global favourite roamed by Settings Sync), a warning balloon says *The project path '<path>' of
favourite '<name>' does not exist; choose where to start.* and the location popup below opens instead.

A favourite without a stored path (every favourite of older versions) always opens the popup *Start '<name>' in*,
also without worktrees, outside git, or when `git` fails. It is built in the background, anew for every start, and
lists from top to bottom:

1. **Project root** – first and selected, with the absolute project root in grey; starts in `.`.
2. A separator **Worktrees**, then every other non-bare worktree of the IDE project root
   (`git worktree list --porcelain`) with its branch (the folder name when detached) and its absolute path in grey; the
   worktree the project root lies in is not listed again. Omitted when there is no other worktree.
3. A separator **External**:
   - **Open External Folder…** (folder icon) – a folder chooser *Start '<name>' in Folder*; choosing a folder starts
     the favourite there (its absolute path) and records it as a recent external folder; *Cancel* starts nothing.
   - Up to **10 recent external folders**, most recent first: the folder name, its absolute path in grey, and an inline
     **X** (*Remove from Recent Folders*). Choosing a row starts the favourite there and moves the folder to the top.
     The X forgets the folder; the popup closes and opens again at the same place without the row. A folder that no
     longer exists stays listed with *(not found)* after its path (an unmounted volume may come back); choosing it
     shows the error balloon *The folder <path> no longer exists.* and starts nothing.

Speed search filters all rows; **Escape** cancels the start. The popup opens underneath `+`, or in the middle of the
tool window for the start page. Only the *External* section records folders (not the New Sandbox dialog). The recent
folders are global for the IDE, compared by their normalised absolute path, and stored in `options/hole.xml` without
roaming (the paths are specific to the machine); the 11th falls off the end.

The mode is decided by the click on the favourite: a Shift+click starts the chosen location in Debug Shell (the popup
shows *Debug Shell*), and Shift in the location popup is not read. A worktree starts at its top level, also when the
IDE project is a sub-directory of the repository (no sub-directory mapping). Restart and the staged pill changes keep
the chosen location.

Once the location is known, a favourite start goes on like a start from the New Sandbox dialog: with Hole 2.8.0 or
newer, settings Hole refuses are reported before a tab opens (see [Hole communication](#hole-communication)), and for
Claude Code and Codex the [session popup](#agent-sessions) may ask which session to continue.

### Sandbox tab body

The tab body has a small header and, below it, the interactive terminal with the Hole sandbox output.

Hole's own interactive prompts (e.g. `Update agents now? [Y/n/s]`, project trust) are left in the terminal for the
user to answer. The plugin does not intercept them.

**`Escape`** in a sandbox terminal always goes to the program (e.g. interrupts Claude Code); it does not move the focus
to the editor as in other tool windows. The Terminal plugin's "Move focus to the editor with Escape" advanced setting
does not apply to sandbox tabs.

The **header** shows, in this order:

- the **Project**, by the git checkout the sandbox's project directory lies in (the absolute path is in the tooltip):
  - `main` — the main worktree of the IDE project's repository,
  - `app-worktrees/fix (worktree)` — a linked worktree of the IDE project's repository (parent and project folder),
  - `tools/lib (external)` — the main worktree of another repository,
  - `tools-worktrees/fix (external worktree)` — a linked worktree of another repository.

  The repository is the IDE project's when the IDE project root lies in one of its worktrees (so an IDE opened in a
  linked worktree still shows `main` for the main one). The checkout is decided once per tab by
  `git worktree list --porcelain` in the background; until then, and when the folder is not in a git repository or
  git is missing or fails, the project folder name is shown,
- a *Debug Shell* pill for debug runs,
- the **Network** mode: a yellow `RESTRICTED` pill by default, a red `UNRESTRICTED` pill when the sandbox was started
  with `-u` (`flags.unrestricted` of `hole list`); while the sandbox runs, clicking the pill **stages** unrestricted
  network toggled for the next restart (see *Staged changes* below; the favourite is not changed). The allow list
  itself is shown only in the *Network…* window,
- whether the Docker-in-Docker sidecar is enabled (`ON` / `NO`); while the sandbox runs, clicking the pill stages
  Docker-in-Docker toggled (see *Staged changes* below; the favourite it was started from is not changed),
- a small toolbar at the right end with **Apply** (shown with its text, only while changes are staged and the sandbox
  runs or has exited; tooltip *Restart the sandbox with the staged changes*), **Sandbox Information** (an outlined
  *i*, opening a dialog with the instance ID, copyable), **Restart** (enabled while the sandbox runs or has exited), **Network…** and
  **Libraries…** (both enabled only while the sandbox runs), and last a **Settings Files** gear (enabled once Hole
  has reported the instance).

A click on the **Settings Files** gear opens a small popup titled with the `hole list` labels (e.g. *Settings used:
global(~/.hole/settings.json)+project*, overrides as `project(<path>)`, `none` without settings files) with two items,
**Global** and **Project**; a file not used by this sandbox (missing, or created after the start) reads *Global (not
used; restart to apply after creating it)*. Choosing an item runs `hole settings get global` / `hole settings get
project <sandbox project path>` in the background and opens the file in an IDE editor; when Hole reports that it does
not exist, the plugin asks *The project settings file … does not exist. Create it from Hole's template?* and runs
`hole settings create …` (a file created meanwhile is simply opened). Other failures (e.g. a relative
`HOLE_SETTINGS_FILE`) end in a balloon with Hole's message. A worktree sandbox opens its worktree's file.

The instance ID (in the information dialog) is known from the start (the plugin chooses it). The header fields (the
project first) are rendered lazily, with skeleton placeholders until Hole reports the instance. While the sandbox is
stopping, the header shows *Stopping for N s* (*Restarting for N s* during a restart), and after 30 seconds it offers a
**Force Stop** button.
After Hole has failed, the header shows *Exited with code N* with a **Close** button, and the toolbar's **Restart**
starts it again; the Network and Docker pills stay plain labels then.

**Staged changes.** A click on the Network or Docker pill of a running sandbox neither asks nor restarts: the pill
shows the **target** value (e.g. Docker `ON` while the sandbox runs without it) with a small warning icon left of the
text, and **Apply** appears in the toolbar. The tooltip of a staged pill reads *Not applied: the sandbox runs with
Docker-in-Docker off. Apply restarts it with Docker-in-Docker on. Click again to undo.* (likewise *unrestricted
network on/off*); an unstaged clickable pill reads *Click to turn Docker-in-Docker on (applies on restart)*. A second
click toggles back to the running value and removes the change; when nothing is left, Apply disappears. The staging
belongs to the tab and lives in memory only: it is not written to the favourite, it dies with the tab, it survives the
sandbox exiting with an error (the plain-label pills keep showing the staged target with the marker, and Apply stays),
and while a restart is pending (*Restarting for N s*) the pills keep showing the target. It is dropped once a new
process has started with the staged values; a restart that was refused (e.g. the shell environment could not be read)
keeps it. **Every restart of the tab takes the staged changes**: Apply, the toolbar Restart, and the restart offered
by the Network and Libraries windows on close.

**Restart** of a running sandbox (Apply, toolbar, Network or Libraries window) always asks first: *Restart 'claude'
in 'my-project'? The agent session ends and a new sandbox starts in this tab.* — or, when the tab tracks the agent's
session ([Agent sessions](#agent-sessions)), *Restart 'claude' in 'my-project'? The sandbox restarts and the agent
continues its current session when it can.* —, naming the staged changes in the order of the pills (*Restart 'claude' in 'my-project' with unrestricted network disabled and Docker-in-Docker enabled? …*),
plus *N network entries added with 'hole modify' will be lost.* when `hole list` reports runtime entries. *Cancel*
keeps the staging. There is no *Do not ask again*. Restart of an exited sandbox (Apply or toolbar) asks nothing:
there is no agent session to lose. See [Sandbox lifecycle](#sandbox-lifecycle)
for what a restart does.

### Runtime network

**Network…** opens a non-modal window for the running sandbox, like Hole's `hole modify` TUI, titled
`Network · my-project · claude (k3x9a2)`. One window per sandbox (pressing *Network…* again brings it to the front);
it closes when the sandbox restarts, stops or its tab closes. Three tabs:

1. **Allowed** (`network.allow`): table *Entry* | *Source* (`settings`, `agent:<name>`, `runtime`) | *Saved in*
   (`global`, `project`, `global, project` or empty) with **Add…**, **Remove** and **Refresh** (see
   [Saved entries](#saved-entries)). In a sandbox started with `-u` it shows *Unrestricted network: everything is
   already allowed* and is read-only.
2. **Host gateway** (`network.hostGatewayDomains`): the same table and actions; it stays editable with `-u`, while
   the *Blocked* tab then shows nothing (nothing is blocked).
3. **Blocked** (`network.allow list-blocked`): *Name* | *Count* | *Last seen* (local time), newest first. **Allow**
   (`name:443,80`), **Allow on Ports…** (`name:`) and **Allow `*.parent`** (`*.<parent>:443,80`, only when the parent
   has at least two dots, like Hole's `WildcardFor`) open the Add input prefilled, so the entry is seen before it is
   applied; also in the context menu, double-click = Allow. After an add the list is reloaded (allowed names
   disappear).

The Add input takes one or more entries separated by spaces, with Hole's syntax hint (`example.com`,
`*.example.com:443,80`, `db.example.com:5432`). **Add** (in every tab, Allowed and Host gateway included) first opens a
popup under the button asking how long the entries stay:

1. **Only Until the Sandbox Stops** — the default (Enter); runtime entries only, as before.
2. **Also Save to Global Settings** — the runtime add, then the entries are appended to the setting's array
   (`network.allow` / `network.hostGatewayDomains`) of the global settings file.
3. **Also Save to Project Settings** — the same with the project settings file of the sandbox's project directory.
   The popup notes *Project settings: the next start asks you to trust the change*: Hole gates the `network.*` keys of
   a project file behind its trust prompt (or *Trust project settings*, `--trust-project`).

Escape closes the popup and keeps the input open. The file is saved only after Hole applied the runtime add (which
also validates the entries). Hole names the file (`hole settings get`); a missing one is created from Hole's template
(`hole settings create`) without another question. The entries go to the top-level setting, never into `profiles`;
entries already in the array are skipped, everything else in the file is kept (two-space indent, key order). The
change goes through the file's IDE document, so unsaved edits of an open editor are kept and it can be undone; the
file is on disk before Hole is asked anything about it again, and a save that did not reach the disk (e.g. a read-only
file) is a failed save. The input
closes once the save is done; the list then shows the entry with source `runtime` (Hole reports it so until the
sandbox restarts) and *Saved in* `global` / `project`. When saving fails (e.g. the file is not valid
JSON, or `network` is not an object), the input closes and the window shows *Allowed in this sandbox, but not saved
to the global settings: <reason>*; the runtime entries stay.

#### Saved entries

Hole reports only that an entry comes from `settings`, not from which file. So on every load of the Allowed / Host
gateway list the plugin also asks Hole for both settings files (`hole settings get`, never creating one) and reads
their top-level setting, comparing entries in Hole's canonical form (host in lower case, ports sorted, `80,443` when
none are given: `Example.com` in a file matches the listed `example.com:80,443`). *Saved in* names the files holding
the entry; `profiles` and agent entries are not looked at. The files are read through their IDE documents, so unsaved
editor changes count; a file that is not valid JSON counts as empty.

**Remove** is enabled when every selected entry is `runtime` or saved in a settings file:

- Only runtime entries that are in no file: removed at once, no question (as before).
- Any entry in a settings file: one confirmation lists each entry and where it goes from (*this sandbox*, *the global
  settings file*, *the project settings file*). Then the runtime entries are removed (one `hole modify … remove`),
  then every matching value is removed from the top-level setting of each file. A failure shows *Not removed from the
  settings: <reason>* in the window.
- An entry in force from `settings` stays in the gateway until a restart. The restart is not asked right away, so
  several adds and removes can be made first: when the user closes the window (*Close*, Esc, the title bar) after at
  least one such removal, the usual **Restart Sandbox** confirmation appears once (the standard one, with no extra
  reason; the Remove confirmation already said that closing offers it). The window closed by the sandbox tab (stop,
  restart, exit) asks nothing. *Cancel* keeps the sandbox running: the entry stays listed until the restart with
  *Saved in* *removed — restart to apply* and, when selected, *Removed from the settings files — in force until the
  sandbox restarts* (the sandbox tab remembers these removals per instance, so a reopened window still marks them; a
  restart clears them). Selecting an entry in force from a file shows *From settings — Remove edits the settings
  file; closing this window offers a restart to apply it*.
- Entries in no file and not `runtime` cannot be removed: an agent's shows *From an agent — cannot be removed*; one
  from settings that is in neither file (a profile's, or one removed by hand while the sandbox runs) shows *From
  settings, but not in the top level of either file (a profile?) — edit the file*.
- **Profile sources** (Hole 2.8.0 or newer, sandbox started with a profile): on every load the window runs
  `hole settings resolve <agent:profile> <project>` with the sandbox's environment. An entry that is in the merged
  setting but in neither file's top level shows *Saved in* `profile '<profile>'` and, when selected, *From the profile
  '<profile>' (or a profile it extends) — edit the settings file*. `resolve` reads the files on disk while the window
  reads the IDE documents: while a settings file has unsaved changes, a grey hint *Profile sources reflect the saved
  files* is shown (the window does not save the documents). With an older Hole, or when Hole refuses the settings,
  the window behaves as without profile sources.

Unlike the TUI, **every confirmed add or remove is applied at once** (one `hole modify … add|remove v1 v2…` call, one
gateway apply); Hole cannot apply additions and removals together, so staging would not be atomic. The entry lists
load on open and after each change, the blocked list on open, on *Refresh* and after each add — never on a timer,
because `list-blocked` reads the gateway's whole log. All calls run in the background (30 s timeout) and disable the
actions while they run. Errors by Hole's exit code: 2 → Hole's message under the input, which stays open (e.g. a host
gateway conflict); 3 → *The sandbox is not running or still starting* (for a sandbox started by an older Hole with a
*Restart Sandbox* button); 4 → *The gateway did not apply the change; the previous allow list is still in force* with
Hole's message; anything else → Hole's message.

### Libraries

**Libraries…** opens a non-modal window for the sandbox, titled `Libraries · my-project · claude (k3x9a2)`, that
edits the top-level `libraries` of the global and project settings files (Hole cannot change the mounts of a running
sandbox, so every change applies on the next start). One window per sandbox (pressing *Libraries…* again brings it to
the front); it closes when the sandbox restarts (a new instance) or its tab closes, but it **stays open when the
sandbox exits with an error**, so a library can be fixed before it is started again.

The table *Host path* | *Mount path* | *Access* (`read-only` / `read-write`) | *Source* lists:

- `global` / `project` — the top-level `libraries` of the settings files, read through their IDE documents (unsaved
  editor changes count). Hole merges the two files per **literal** key: the same key in both is listed once as
  `project (overrides global)` with the merged value (two objects merge field by field, so a project entry without
  `readwrite` keeps a global `readwrite: true`; any other combination takes the project value). An entry that is not
  a string or an object with a `path` shows *(not a valid library value)*.
- `this start` — the `--library` values of the sandbox's start (New Sandbox or favourite; read-only here); a value
  without a mount path is mounted at its host path, like Hole does. The image paste folder is not listed.
- A host path that names the same directory as another row under a different key (`~/lib` and `/home/me/lib`,
  compared after `~` expansion, relative paths in the project directory, without `$VAR` expansion) is marked `⚠`;
  selecting it says *Same directory as … — Hole mounts only one of them*, or that the `--library` value of this start
  wins.
- `profile '<profile>'` (Hole 2.8.0 or newer, sandbox started with a profile) — merged `libraries` from
  `hole settings resolve` whose key is in neither file's top level, read-only (selecting one says *From the profile
  '<profile>' (or a profile it extends) — edit the settings file*). Resolved on every load with the sandbox's
  environment; while a settings file has unsaved changes a grey hint says *Profile sources reflect the saved files*.
- The git worktree links are **not** listed (with an older Hole neither are the profile's libraries); a grey note
  under the table says so. A file that cannot be read (not valid JSON, `libraries` not an object) counts as empty and the window says
  why.

The first time the window opens for a sandbox instance it remembers the files' libraries (the tab keeps this
snapshot per instance, so a reopened window still compares with it; a restart takes a new one). It is not taken
while a file cannot be read, so a repaired file does not show all its libraries as changed. Rows that differ
from it are marked *restart to apply* in *Source*; libraries that left the files stay listed as *removed — restart to
apply* (still mounted until the restart). Changes made in the files before the first opening are not marked.

Actions (all run in the background; the buttons are disabled meanwhile):

- **Add…** — a dialog with the host directory (folder chooser), the mount path (prefilled with the host path, Hole's
  `--library` default; the settings file needs it written out), *Read-write* and **Save to** *Global settings (every
  project)* or *Project settings*; the project choice notes *The next start asks you to trust the project's settings
  again* (Hole gates `libraries` of a project file behind its trust prompt, and any change of them asks again). The
  mount path must be absolute, in the sandbox home (`~/…`) or start with a variable (`$HOME/…`, expanded by Hole). In the background the host path must be an existing
  directory (not checked for a path with `$`, which Hole expands from its environment first) and must not already be in the chosen file (also not under another key for the same directory); a
  failure is shown in the dialog, which stays open. A missing file is created from Hole's template
  (`hole settings create`) without another question. A read-only library is written in the shorthand
  `"~/lib": "/libs/lib"`, a read-write one as `{"path": "/libs/lib", "readwrite": true}`. The plugin does not check
  whether the global settings file would lie inside the library (Hole refuses that only for a `HOLE_SETTINGS_FILE`
  override and reports it in the tab).
- **Edit…** (or double-click) — the mount path and *Read-write* of a library of a file; a `project (overrides
  global)` row edits the project file. A shorthand stays a shorthand unless it becomes read-write; an object keeps
  its form and gets both `path` and `readwrite` written out (an explicit `false` is the only way to switch off a
  global `readwrite: true` from the project file). Saving without a change writes nothing.
- **Remove** — a confirmation names the file: *Remove ~/lib from the global settings file?* with *This affects every
  project.*, or for the project file the trust note (and *The global entry for it applies again.* for an override).
  `this start` rows and removed rows cannot be edited or removed.
- **Refresh** reloads both files.

Every change edits the file through its IDE document (undoable, unsaved editor edits kept), keeps everything else in
the file (two-space indent, key order, untouched entries in their form) and never touches `profiles`. When the user
closes the window (*Close*, Esc, the title bar) after a change, the usual **Restart Sandbox** confirmation appears
once while the sandbox runs; *Cancel* keeps it running with the rows marked. Once the sandbox has exited, no question
is asked: the window shows *The sandbox has exited: press Restart in the sandbox header to start it with the changed
libraries.* The window closed by the sandbox tab asks nothing.

*Libraries…* is enabled only while the sandbox runs; the EXITED flow above applies to a window opened while the
sandbox was running.

### Agent sessions

For **Claude Code** and **Codex**, the plugin can offer the agent's sessions of the location at start and let a
Restart continue the session the sandbox was running. It needs Hole 2.8.0 or newer (`hole settings resolve`) and a
`files.include` (or `libraries`) entry that brings the agent's folder from the host — e.g. `"~/.claude": "~/.claude"`
and `"~/.codex": "~/.codex"`; without one, sessions do not survive the sandbox and nothing is tracked.

**Where the sessions are.** From the resolved settings, by Hole's own rules: the agent's folder in the sandbox is
`~/.claude` / `~/.codex`, or `CLAUDE_CONFIG_DIR` / `CODEX_HOME` when `environment` sets it to a non-empty value
(`$VAR` and `$HOME` expanded like Hole does; a value that is not absolute then, or keeps an undefined variable, turns
tracking off). The host folder is the one the mount in effect puts there: of the
`files.include` and `libraries` entries (and the project mount) whose container path is that folder, a parent of it,
or a folder below it that still covers the sessions (`projects` for Claude, `sessions` for Codex), the longest wins;
a host path that does not exist mounts nothing. A profile that remaps the folder therefore lists that folder's
sessions. There are no folder settings in the plugin.

**Consent.** Asked **once per agent type**, at the first start of that agent with Hole 2.8.0 or newer whose settings
mount the agent's folder (never in Debug Shell): *Track Claude Code sessions in Hole sandboxes?* with the reason —
the plugin reads the agent's session files to offer them at start, and adds a hook that reports the current session
so a Restart can continue it — for Codex also *Codex will ask you once to trust this hook.*, and that it can be
changed in *Settings › Tools › Hole*. Buttons **Track Sessions** / **Not Now**; both answers are stored, closing the
dialog counts as *Not Now* for this start and stores nothing. Either answer continues the same start. The settings
page has a group *Agent sessions* with *Track Claude Code sessions* and *Track Codex sessions* (disabled with
*Needs Hole 2.8.0 or newer.* when the last probe found an older Hole). The choices are stored in `options/hole.xml`,
not roamed.

**Older Hole.** With a Hole the plugin supports but without `resolve`, session tracking is off and no consent is
asked. Once per IDE run the tool window shows *Agent session tracking needs Hole 2.8.0 or newer. Run `hole update`.*
with **Don't show again** (stored) and **I have updated**, which probes Hole again and answers *Session tracking will
be offered at the next start of Claude Code or Codex.* or *Still Hole <version>.*

**Session popup.** A popup styled like the favourites popup, titled *Start '<agent spec>' in '<project>'*, at the
mouse pointer like the favourites and location popups: first **+ New Session**, then a separator *Sessions* and the
sessions, newest first. When the start will probably ask (Claude Code or Codex with the consent given, no Debug
Shell, and the last probe found Hole 2.8.0 or newer), it opens **at once**, with *Loading sessions…* (not
selectable) under the separator while the shell environment is read, the settings are resolved and the sessions
are listed; *New Session* can be chosen meanwhile. Then the popup is replaced at the same place by one with the
sessions; when there turns out to be nothing to offer (no mount, an argument conflict, no sessions), the list says
*No sessions found* (not selectable) and the popup waits: *New Session* starts, Esc starts nothing. When the start
fails before (e.g. Hole refuses the settings), the popup closes and the error is reported as without it. Otherwise (e.g. right after
the consent question) it opens only when the sessions are listed, and only when there are some. Each row shows the title (the first
prompt, on one line and cut, when there is none) and, in grey on the right, the git branch, the relative time
(*just now*, *5 min ago*, *3 h ago*, *yesterday*, *4 days ago*, then the date) and *(open in another tab)* for a
session current in another tab of this project; the tooltip shows the first prompt. Speed search filters by the
row text. Choosing a session starts the agent in it, *New Session* starts a new one; **Esc** (the ad text says *Esc
starts nothing*), a click outside or closing the project starts nothing and tells nothing — also while the sessions
are loading. Both entry points (New
Sandbox and favourites) show it.

- **Claude** sessions are the transcripts `<folder>/projects/<encoded project path>/<id>.jsonl` of this project's
  real path, newest 50; each shows only when it has a prompt that is not a local command (a `/clear`-only session is
  left out). The title is Claude's last `ai-title` / `agent-name`.
- **Codex** sessions are the rollouts `<folder>/sessions/YYYY/MM/DD/rollout-*.jsonl` whose `cwd` is the project, newest
  day first, at most 50 sessions, 30 days back and 2 000 files read; the title is the newest name in
  `session_index.jsonl`, otherwise the first prompt. Compressed rollouts (`.jsonl.zst`) are skipped. The plugin does
  not read Codex's SQLite index.

**The hook.** Every `hole start` of a tracked tab gets a folder of its own, `~/.hole/idea-session/<instance ID>/`,
mounted read-write with `--library <folder>:/tmp/hole-idea-session:rw` after the image paste folder; it is deleted
when the process has exited (and swept after a crash, like the paste folders). The agent's `SessionStart` hook runs
`cat >> /tmp/hole-idea-session/events.jsonl; echo >> /tmp/hole-idea-session/events.jsonl` — byte for byte the same in
every start and release — and so reports the session on startup, after `/clear` and after a resume. Claude gets it
with `--settings /tmp/hole-idea-session/claude-settings.json` (a settings layer with only the hook, so the user's own
settings and hooks stay), Codex with `-c hooks.SessionStart=[…]`; Codex asks once in its own *Hooks need review* to
trust it, and the plugin never passes `--dangerously-bypass-hook-trust`. The resume arguments follow:
`--resume <id>` (Claude), `resume <id>` (Codex).

**Restart.** A restart (and the relaunch of an exited tab) continues the session the exited process was running: the
last session its hook reported, otherwise the session it was started to resume (Codex reports a resumed session only
with the first prompt). It resumes only when that session's transcript is a conversation of this project; otherwise
it starts a new session. When a run that resumed a session exits non-zero by itself before its hook reported anything,
the next Restart starts a new session — so also when the failure came from Hole (e.g. Docker not running); once the
hook reported, the session ran, and a later crash keeps it. The duplicate-ID retry keeps the
session.

**Tracking is off** for a start when Hole is older than 2.8.0, the consent is not given, no mount brings the agent's
folder, the start is a Debug Shell, or the agent arguments conflict — the user's *Agent arguments* or
`agents.<agent>.args` of the settings, checked as one list. Both agents: a `--`. Claude: `--settings`, `--resume`, `-r`, `--continue`, `-c`, `--session-id`,
`--fork-session`. Codex: `resume`, `fork`, `exec`, `review`, a `-c` / `--config` override of the `hooks` table, and a
positional argument (a prompt) that does not follow an option written without `=`. The sandbox then starts exactly as
before.

### Image paste

An agent in the sandbox cannot read the host clipboard, and the terminal pastes text only. So in a sandbox tab,
**`Cmd+V`** (the terminal's paste shortcut; on other systems its shortcuts, e.g. `Ctrl+Shift+V`, `Shift+Insert`) and
**`Ctrl+V`** on every system, pressed with an **image on the clipboard**, save the image as PNG into the sandbox's paste folder and type its
container path into the terminal as a bracketed paste (`ESC[200~/tmp/hole-idea-paste/20261027-101503-1.png ESC[201~`,
no Enter); Claude Code turns it into `[Image #1]`. Without bracketed paste mode (e.g. a debug shell) the path is typed
plain. With text on the clipboard both keys behave as before. When the clipboard holds both an image and text (e.g.
cells copied from a spreadsheet on macOS), the image wins, so screenshot tools that also put a file name there work. Only a key press in the IDE reads the clipboard;
nothing inside the sandbox can read it (writing to it is described in [Copy to the clipboard](#copy-to-the-clipboard)).

- **Paste folder**: `~/.hole/idea-paste/<instance ID>/` (the parent is private, `0700`), mounted read-only with
  `--library ~/.hole/idea-paste/<ID>:/tmp/hole-idea-paste` after the user's libraries; the command preview shows it.
  It is created before every `hole start` (also the duplicate-ID retry and a restart, which get a new folder) and
  deleted when the process has exited. Folders left behind (project closed, IDE killed) are removed when the plugin
  first needs a project's sandbox manager (tool window, New Sandbox): those not of a running instance in
  `hole list --json` and older than 10 minutes.
- **Off**: when *Image paste* is unticked, the folder path contains `:` or `$` (Hole cannot mount it), or it cannot be
  created, the sandbox starts without the mount; a paste of an image then tells the user why, once per sandbox.
- **Limits**: one clipboard image per paste, at most 10 MB as PNG; failures (too big, not readable, the sandbox
  ended) show a balloon and type nothing. Copied image files and drag and drop are not supported.
- With a global `files.exclude`, Hole warns about entries that match nothing in the paste folder at every start.

### Copy to the clipboard

Programs in the sandbox copy text to the host clipboard through **OSC 52** (`ESC ] 52 ; c ; <base64> BEL`): Claude
Code's `/copy` (in the container it has no native clipboard tool), Codex, neovim, tmux with `set-clipboard on`. The
terminal of a sandbox tab drops the sequence, so the plugin reads it from the output itself, decodes the text and puts
it into the host clipboard. The status bar of the project shows `Hole: copied N characters from <tab title>`; no
balloon, the agent confirms the copy in the terminal itself.

- **Never read**: a query (`ESC ] 52 ; c ; ?`) is ignored and gets no answer; the sandbox still cannot read the host
  clipboard.
- **Targets** (`c`, `p`, `s`, `0`–`7`, empty) are not distinguished: every write goes to the system clipboard.
- **Invalid** payloads (not base64, not UTF-8, empty) are ignored. Unlike xterm, an empty payload does not clear the
  clipboard: nothing in the sandbox can wipe it.
- **Limit**: a payload over 1 MiB of base64 (about 768 KiB of text) is dropped whole and the status bar shows
  `Hole: text from <tab title> too large to copy`. Claude Code itself writes no longer sequence.
- **Always on**, no setting: in a regular terminal with OSC 52 support the same sandbox can already write the
  clipboard, so a switch would protect against nothing; every write is visible in the status bar.
- Not guaranteed: OSC 52 wrapped in a DCS passthrough (`ESC P tmux; …`) by a multiplexer the user runs inside the
  sandbox; it is not recognised as such and may or may not be copied.

### File path links

A file path in the sandbox output is a link that opens the file in an IDE editor, at the line and column of a
`path:line` or `path:line:column` suffix. An absolute path is taken as it is (Hole mounts the project, libraries and
worktrees at their host paths), a relative one against the sandbox's project directory. Only existing files and
directories are linked; files the agent has just created are linked too.

Claude Code wraps its output itself, so a long path breaks mid-word into two lines (`…/service/PublishedCampaignSer`,
then `    vice.java`). The terminal sees two separate lines, and neither part is a path on its own. The plugin links
the **continuation** to the joined file when:

- the first part is a path token with a `/` that ends the line at most 8 columns before the right edge of the
  terminal (a full stop or `/` may follow it),
- the continuation is the first token of a following line, with at most 2 other lines in between, and
- the joined path is an existing file.

The first part stays plain text. A path wrapped over more than two lines is joined part by part, and only its last
part is linked.

**Tables** drawn with box characters (`│`, as Claude Code renders Markdown tables) wrap inside their cells. Each cell
is handled like a line of its own: the first part ends at the cell's right border (one character of slack before the
padding), and the continuation is the first token of the cell at the same position (first, second, …) on a following
table line. A horizontal rule (`├───┼───┤`) starts a new table row, so no cell continues across it.

Other layouts (a path split across columns, other programs' own wrapping) are not joined.

### Send a selection to the agent

Selected lines of an editor go to the agent of a running sandbox as a reference with a note, without copying them by
hand.

1. Select text in a text editor and open *Show Context Actions* (`⌥↵` / `Alt+Enter`) or click the bulb. The list
   contains **Hole: Send Selection to Sandbox…** whenever the selection is not empty, whether a sandbox runs or not.
2. Choosing it opens the **Send to Agent** dialog (modal, centred) in the IDE window of that editor:
   - **Reference** (read-only): an `@` mention, `@<path>:<first>-<last>`, or `@<path>:<line>` for one line; lines
     are 1-based, a selection that ends at the start of a line leaves that line out. The path is relative to the
     chosen sandbox's project directory when the file is inside it, else absolute.
   - **Sandbox**: the running agent tabs of that window's Hole tool window (mode *agent*, state *running*; Debug
     Shells and starting, stopping or exited tabs do not count), shown as
     `<agent> · <terminal title> · <instance ID> — <folder>` (the title once the agent set one); preselected is the
     tool window's selected tab when it is one of them, else the first. **When none runs**, the dialog says *No
     agent is running in the Hole tool window. Start one to send a note.*, the note cannot be typed and *Send* is
     disabled. The list is the one of the moment the dialog opened.
   - **Note**: a text area with the focus, at most 8,192 characters (UTF-16 code units); it may be empty, then only
     the reference is sent.
   - **Send** (`⌘↵` / `Ctrl+Enter`); `Escape` or closing the dialog cancels.
3. *Send* types into the chosen tab, as one bracketed paste, and presses Enter:
   ```
   <reference>
   <note>
   ```
   Line breaks are sent as LF; control characters other than LF and TAB are removed from the note and the path. The
   dialog closes and the tool window comes to the front with that tab selected.
4. Nothing is typed, and the user is told why, when
   - the tab ended or restarted meanwhile (another instance ID): *The sandbox <id> is no longer running.*
   - the program in the tab has not asked for bracketed paste (the agent is still starting, or the tab is not at an
     agent's input): *The agent in <id> is not ready for input.*

   When the send is not confirmed within 10 s, the dialog stays open and a warning *Note not confirmed* asks to
   check the sandbox before sending again (the note may still arrive). A file path longer than 4,096 bytes is
   refused.

Text already typed in the agent's input goes out together with the note. Claude Code queues a message sent while it
works; Codex takes it as steering. A file outside the project directory is referenced by its host path, which means
something inside the sandbox only when a library mounts it at the same path.

> **IntelliJ:** the action is an intention (*Settings › Editor › Intentions*, category *Hole*), offered in every
> language and also in a read-only file, for a file with a path on the host — not for a file inside an archive or one
> that exists only in memory. With several carets it takes the first selection in the document, as *Send to Hole…*
> does. Neither entry is offered on Windows, where the plugin runs no sandboxes. The plugin opens the dialog itself,
> in the window the action was invoked in, also when that window's Hole tool window was never opened (the dialog
> then says that no agent runs). A refusal of step 4 and *Note not confirmed* show in the dialog, which stays open
> and keeps the note; *Send* closes the dialog once the terminal has taken the text. Whether the program asked for
> bracketed paste is read from the tab's terminal emulator. In a diff viewer the intention is listed only on a side
> that shows the file on the disk; see *Send from the diff viewer and the Changes view*. While an agent runs, the
> IDE's floating selection toolbar has a button for the same action; see *Send button at the selection*.

> **IntelliJ:** a project opened through a symbolic link gets absolute references: Hole lists the sandbox's project
> directory by its real path, while the IDE gives the file's path through the link, so the file is not recognised as
> inside it.

### Send files to the agent

Files and folders selected in the Project view, or the file of an editor tab, go to the agent the same way.

1. The context menus of the Project view, of an editor tab and of the editor have **Send to Hole…** (with the Hole
   tool window's icon). In the editor it sends the selected lines (the first selection) like *Hole: Send Selection
   to Sandbox…*, or the file without lines when nothing is selected. It is also in Find Action, where it acts on the
   focused editor like the editor's menu, and with nothing to send only says *Select files or folders in the Project
   view, or text in an editor, to send them to a sandbox.*
2. Choosing it opens the **Send to Agent** dialog, as for a selection, with these differences:
   - **Reference** (read-only) for one file or folder, **References** (read-only, up to four lines, then it scrolls)
     for more: one `@` mention per line, `@<path>`, relative to the chosen sandbox's project directory when inside
     it, else absolute. A folder ends with `/`; the project directory itself is `@./`. There are no line numbers.
   - The note's placeholder speaks of *these files*.
3. *Send* types the mentions, one per line, and the note under them, as one bracketed paste followed by Enter;
   everything else (cleaning, refusals) is as for a selection.

At most 100 files and folders whose absolute paths take at most 8 KiB together go at once (about 60 files of a deep
source tree); with more, a warning says *Too many files to send at once: select at most 100 files and folders, with
paths of at most 8 KiB together.* and no dialog opens.

> **IntelliJ:** the entry sits below the copy and paste entries of the three menus, and next to the IDE's own *Add
> to Agent Context* in an IDE that has it (2026.3 with the bundled agent plugin; that entry feeds the IDE's agent
> chat, not a sandbox). It is an action of the Keymap, so it can get a shortcut. From Find Action or a shortcut it
> acts on what had the focus: the editor, else the files selected there (e.g. in the Project view). The file of an
> editor is the file of its document. Files without a path on the host are left out; a context menu with nothing left
> does not show the entry. The dialog opens without bringing the tool window to the front first; it comes to the
> front after *Send*, as for a selection.

### Send from the diff viewer and the Changes view

> **IntelliJ:** a section of this plugin only. In OpenIDEA the diff panes' menu takes no plugin entries and a command
> never gets a diff pane as its editor (its *Known limitations*), and its plugin API has no menu for the changed
> files of the commit view, so the OpenIDEA plugin cannot offer this.

*Send to Hole…* is also in the context menu of the editors of a diff viewer and in the context menu of the Changes
view, that is the tree of local changes in the Commit tool window. It sends only what is a file on the disk now.

1. **Side-by-side viewer.** On a side that shows the file on the disk (the working tree side of a local change, the
   local file of *Compare with Branch* or *Compare with Revision*, both sides when two files are compared), the entry
   sends the selected lines, or the file without lines when nothing is selected, as in an editor.
2. **Unified viewer.** When one of the two compared contents is the file on the disk, the entry sends the selected
   lines that exist in that file: lines of the other content inside the selection (the removed lines) are skipped and
   the reference runs from the first to the last line that remains. With nothing selected it sends the file without
   lines. A selection of removed lines only sends nothing, and a notification says *The selected lines are not in
   the file on the disk.* When both compared contents are files on the disk, the file whose lines the viewer
   numbers is sent (by default the right one), and the lines of the other file count as removed lines. While the
   viewer is still computing the differences, the entry sends the file without lines.
3. **A revision is never sent**: the base side of a local change, both sides of a committed change (Git log, file
   history), a deleted file. There the entry is shown disabled, and its description reads *This side of the diff
   shows a revision, not a file on the disk.* From Find Action or a shortcut the same sentence comes as a
   notification.
4. **Changes view.** In the tree of local changes of the Commit tool window the entry sends the selected files like
   the Project view does, without lines. Deleted files are left out; with nothing left the entry is not shown. The
   entry is not in the trees that show the files of an existing commit (Git log, file history, committed changes):
   those are revisions.

The dialog, the limits and the refusals are those of *Send files to the agent*. *Hole: Send Selection to Sandbox…*
(`⌥↵`) is listed in a diff editor only on a side that shows the file on the disk, and not in the unified viewer.
A diff that is open as an editor tab has no *Send to Hole…* in the menu of its tab (the tab is not a file).

### Send button at the selection

> **IntelliJ:** a section of this plugin only. OpenIDEA editors take no plugin toolbar or button at the selection (a
> plugin's popups open centred, and its overlay buttons have fixed anchors, none at the selection), so the OpenIDEA
> plugin cannot offer this.

The small toolbar the IDE floats over selected text has a button with the Hole icon and the tooltip **Hole: Send
Selection to Sandbox…**. It opens the *Send to Agent* dialog for the selected lines, exactly as the context action of
the same name does (with several carets: the first selection in the document).

1. **When it shows.** Only while an agent runs in that window's Hole tool window (a tab in mode *agent* and state
   *running*; Debug Shells and starting, stopping or exited tabs do not count) **and** text is selected in a file
   with a path on the host. Otherwise the toolbar comes up without the button. This is the one entry that follows
   the sandboxes: the context action and *Send to Hole…* in the menus are offered always, a button at every
   selection of every project would not be bearable. The plugin decides from what it already holds in memory: it
   calls no Hole command and reads no file for it, so selecting text costs nothing more with the plugin installed.
2. **Where it shows.** The toolbar is the IDE's, so the button is where the IDE floats one: in the languages that
   have a floating code toolbar (in IntelliJ IDEA for example Java, Kotlin, XML, JSON, YAML, properties and shell
   scripts; in 2026.3 also JavaScript, TypeScript, HTML, CSS and SQL) and in the formatting toolbar of Markdown
   files. The IDE floats no toolbar, so there is no button, in plain text and in languages without such a toolbar,
   in a diff viewer, in a read-only file, inside a code block, a code span or an HTML block of a Markdown file, and
   while a live template is active. *Hole: Send Selection to Sandbox…* (`⌥↵`) and *Send to Hole…* work there as
   everywhere.
3. **Turning it off.** The plugin has no setting for the button. *Customize…* in the toolbar's menu removes the
   button alone; the toolbar's own *Disable* and *Settings › Advanced Settings › Editor* (the floating code toolbar,
   and for Markdown its floating toolbar) hide the whole toolbar.

### New Sandbox dialog

The dialog always opens with **default values** (no memory of previous ad-hoc values), so an ad-hoc start is a single
click. Favourites are an explicit choice of the user; they are not listed in this dialog.

Form fields:

- **Agent** – an editable combo suggesting the built-in agents `claude`, `gemini`, `codex`; any other name can be
  typed. Agent and profile are not validated here: Hole reports a wrong combination at start (before a tab opens with
  Hole 2.8.0 or newer).
- **Profile** – none by default, or a profile defined in Hole settings (`agent:profile`).
- **Project path** – an editable combo box. Default `.`, meaning the IDE project root (the process working directory).
  Any absolute path can be typed. The dropdown suggests all git worktrees of the project (`git worktree list --porcelain`)
  and a *Browse…* item.
- **Hole settings** – links to the settings files, see [Hole settings files](#hole-settings-files).
- **Sandbox options** (checkboxes): Docker-in-Docker sidecar (`--with-docker`), unrestricted network (`-u`), trust
  project settings (`--trust-project`), log network access on exit (`-n`), rebuild images (`-r`), update agents before
  start (`--update-agents`), and **Image paste** (on by default; not a Hole flag, see [Image paste](#image-paste)).
  With Hole 2.8.0 or newer the form runs `hole settings resolve` (debounced, with the IDE project root when the path
  is empty or not a directory); when the settings turn the sidecar on (`container.docker`), the Docker-in-Docker
  checkbox shows checked and disabled with the hint *enabled by the settings*. The favourite and the command keep the
  user's own value; the preview adds *(Docker-in-Docker enabled by the settings)*. A failed resolve shows nothing
  here.
- **Libraries** – repeatable rows of host path and `:rw` flag (`--library PATH[:rw]`).
- **Agent arguments** – free text passed after `--`. For a builtin agent the plugin puts its own arguments before
  them (the user's may start with a subcommand such as `exec`), unless the user already passes the same one: `codex`
  gets `--no-alt-screen` (in its default full-screen mode Codex captures the mouse and opens a clicked file link in
  its own side pane instead of the IDE editor). They show in the command preview, not in the field, and a debug
  start leaves them out like the user's. Builtin variables for the agent's environment are not arguments: see
  [Builtin agent variables](#builtin-agent-variables).
- **Command preview** – read-only, shows both the *Start* and the *Debug* command exactly as they will be executed,
  updated live. The arguments of [session tracking](#agent-sessions) (the hook folder, `--settings`, `-c hooks…`,
  `--resume`) are not shown: whether a sandbox gets them is decided at start. The [builtin agent variables](#builtin-agent-variables)
  (`--env`) are shown once the background checks resolved the settings.

Buttons:

- **Save as Favourite…** – first asks (*Save as Favourite*): *Store the project path '<path>' in the favourite? It
  will always start there. Otherwise the location is chosen at every start.* with **Store Path**, **Choose at Start**
  and **Cancel** (asked also for `.`, which is how a project without worktrees skips the location popup). Cancel
  aborts; otherwise *Edit Favourites* opens with a new favourite prefilled from the current form, with the path as
  typed (`~` not expanded) or without one.
- **Cancel**.
- **Start in Debug Shell** – an alternative run, not a checkbox. It uses the same form, adds `-d`, and leaves out the
  agent arguments (Hole does not accept `-d` together with arguments after `--`).
- **Start** – starts the sandbox in a new tab.

### Edit Favourites dialog

A master–detail dialog: the list of favourites on the left (grouped *This project* / *All projects*, with add,
remove and copy actions, the agent as the tooltip of a row), the same form as New Sandbox on the right, plus:

- **Name**,
- **Stored in** – *This project* (`.idea/hole.xml`) or *All projects* (IDE application settings).

The **Project path** is **optional** here: empty (shown as *Choose at start*) means the location popup at every start
(see [Starting a favourite](#starting-a-favourite)). Its hint reads *Empty: choose the project root, a git worktree or
an external folder at every start. `.` is the IDE project root.*, for *All projects* followed by *An absolute path may
not exist on your other machines (Settings Sync); then the location is asked.* A non-empty path is validated as in New
Sandbox (a relative path against the current project) and stored as typed (`~` is expanded at start); an empty one is
not validated. The settings links and the command preview use the stored path, or `.` when it is empty. Copying a
favourite copies its path. Favourites saved by versions before 2026-10-28 with a `projectPath` option load without a
path (the old values are ignored); the stored path is a new option, `fixedProjectPath`.

### Hole settings files

Both dialogs (and the sandbox header, see above) show links to the settings files. The plugin does not compute their
paths itself; it asks Hole with
`hole settings get global` and `hole settings get project <resolved path>`, which resolve them exactly like
`hole start` (including the `HOLE_SETTINGS_FILE` / `HOLE_PROJECT_SETTINGS_FILE` overrides of the user's shell
environment). The calls run in the background, debounced, and again whenever the project path changes.

- The **global** settings file and the **project** settings file of the selected (resolved) project path: when the
  file exists, its path with *Open* and the icon below. When it does not exist, its path is shown dimmed with
  *(not created)* and a **Create** link. When Hole cannot tell (e.g. Hole is not installed, the project path is not a
  directory, a rejected override), the row is hidden.

**Open** opens the file in an IDE editor tab; an icon next to it opens the file in the system's default editor.
**Create** asks for confirmation and runs `hole settings create global` / `hole settings create project <path>` in the
background (Hole writes its template with `$schema`, so the IDE validates the JSON); the dialog stays open and re-runs
its checks, so the row switches to *Open* and agent / profile suggestions are refreshed. The plugin never passes
`--overwrite` / `--append`.
The plugin does **not** provide a GUI for the settings content in general, because Hole's settings keys change
often. Only a few common day-to-day settings get a narrow editor of their own — the network entries of the
[Network window](#runtime-network) and the [libraries](#libraries) — each limited to its top-level key; everything
else is edited in the file. The files stay Hole's: unknown keys are kept, and the plugin never validates them beyond
the key it edits.

## How it will work

### GUI

It uses existing JetBrains UI components, including the terminal widget from the bundled Terminal plugin.

### Hole communication

Based on the dialog, the plugin builds a `hole start` command line and runs `hole` **directly as the process** of the
tab's terminal (no intermediate shell), with the IDE project root as the working directory. The process ending is
therefore the signal that the sandbox is gone.

**Environment.** Hole runs with the environment of the user's login shell, the one a new terminal tab has: Hole
expands `$VAR` in its settings (`environment`, agent arguments) from its own environment, and finds `docker`/`podman`
on its `PATH`. Before **every start and restart** the plugin reads it anew by running `$SHELL -l -i -c` (with
`INTELLIJ_ENVIRONMENT_READER=true`, at most 10 s), so a changed `~/.zshrc` applies to the next start without an IDE
restart. A read taking longer than a second shows a cancellable background progress *Reading shell environment*;
cancelling it cancels the start. When the environment cannot be read (the shell fails, times out or is missing),
nothing is started and a dialog says *Could not read the environment of your shell (`<shell>`: `<reason>`). Variables
from your shell profile would be missing in the sandbox.* with **Retry** (the same start or restart again) and
**Cancel**; a restart whose read fails leaves the running sandbox alone. The other Hole and git calls (`hole list`,
`hole settings`, `hole modify`, `git worktree list`) use the most recently read environment; before the first
successful read they use the environment the IDE loaded at its start. A running sandbox keeps the environment it
was started with.

The plugin generates the 6-character instance ID (`[a-z0-9]`) itself and passes it with `--instance-id`. The header
metadata and the lifecycle status are read by polling `hole list --json --no-gc` (one unfiltered call for all
sandboxes, fanned out by instance ID; every second while starting, less often afterwards). `--no-gc` keeps each poll from running Hole's cleanup of dead sandboxes, which costs several container
engine calls; Hole still cleans up on every `hole start`. These options were added to Hole for the plugin and
released in **Hole 2.6.0** (see the [Hole README](https://github.com/lukashornych/hole#machine-readable-list)).

**Settings resolved before the start (Hole 2.8.0 or newer).** After the environment read and the probe, every start
and restart (also of a debug shell) runs `hole settings resolve <agent[:profile]> <project directory>` with the
environment of that start, so `HOLE_SETTINGS_FILE` and `$VAR` are the ones `hole start` sees. When Hole refuses the
settings (invalid settings, an unknown profile, an `extends` cycle, an unknown or disabled agent, a bad override
variable), a balloon *Cannot start '<agent spec>' in '<project>': <Hole's message>* appears and **no tab opens**; for
a restart (*Cannot restart …*) the running sandbox is left alone. Hole's message can quote a settings value, so it
is shown only in the balloon and never logged; neither is the printed document. Errors `resolve` does not cover
(project trust, the container runtime, images, hooks) still appear in the tab. The plugin gates on the version only
(`hole version` ≥ 2.8.0; development builds count) and never interprets a failed `resolve` of an older Hole; with an
older Hole nothing is resolved and every path behaves as before.

<a id="builtin-agent-variables"></a>**Builtin agent variables (Hole 2.9.0 or newer).** A builtin
agent may get variables in its container through `hole start --env KEY=VALUE`: `claude` gets
`CLAUDE_CODE_DISABLE_MOUSE_CLICKS=1`. Claude Code's full-screen renderer then keeps the mouse wheel but ignores
clicks (its `scroll` mouse mode), so a clicked file path is opened by the IDE terminal in an editor tab instead of
in Claude Code's own side pane as well; Focus view and the full-screen renderer stay. The variable is undocumented by
Claude Code. The plugin leaves a variable out when the resolved settings' `environment` defines it (`--env` would
win over the settings), so `"CLAUDE_CODE_DISABLE_MOUSE_CLICKS": "0"` there turns it off. The variables are decided
once per start or restart from the resolved settings and passed by every attempt of it (duplicate-ID retry), to the
debug shell too. They are passed only when the probe found a Hole with `--env` (`hole version` ≥ 2.9.0; development
builds count): an older Hole rejects the option and the start would fail. The command preview shows them once the
form's background checks resolved the settings. With an older Hole the same can be set by hand in the settings'
`environment`.

**Minimum Hole version: 2.6.0.** The plugin reads `hole version` (`hole 2.6.0`, `hole 2.6.0 (go install)`; development
builds count as supported). For an older Hole it shows the notice "This plugin needs Hole 2.6.0 or newer. Run
`hole update`." and disables starting sandboxes. When the version cannot be determined, starting stays possible and
Hole shows its own error in the tab. There is no fallback to parsing terminal output or the `hole list` table.

**Stopping.** Following Hole's contract for stopping a sandbox from another program, the plugin signals the **process
group** of `hole start` (`kill(-pid, …)`): `hole` runs directly as the pty process and leads its own process group, so
the group signal also stops a running image build or container start instead of waiting for it. The plugin never
signals the process tree (that would also hit Hole's teardown watchdog, which runs in its own session) and never
writes Ctrl-C (`0x03`) to the pty.

### Sandbox lifecycle

- **Sandbox ends from within** (e.g. `/exit` in the agent): Hole tears down, the `hole` process exits, the tab closes and
  the previously selected tab is selected.
- **Hole fails** (the `hole` process exits with a non-zero code without the plugin having stopped it, e.g. an unknown
  profile or Docker not running): the tab stays open so the error output can be read, the header shows
  *Exited with code N* with a **Close** button; the toolbar's **Restart** starts it again. Stops requested by the plugin (tab close, Force Stop,
  IDE exit) always close the tab, whatever the exit code (Hole exits with 130 on SIGINT).
- **Tab is closed by the user**: no confirmation. The plugin sends SIGINT to the process group of `hole start`, the
  tab shows the stopping state, and when the process exits the tab closes and the previously selected tab is selected.
  After 30 seconds the header offers *Force Stop*, which sends SIGKILL to the process group; Hole's watchdog survives
  it and finishes the teardown in the background.
- **Restart** (header toolbar, Apply, Network window, Libraries window; only while running; with the staged pill
  changes): SIGINT to the process group like a
  close; once the process has exited, `hole start` runs again **in the same tab** with a **new instance ID** (after
  Force Stop or Hole's relay timeout the old one is still taken), the same mode (agent / debug shell), the possibly
  changed config, a freshly read shell environment and a fresh probe of Hole (executable and environment may have
  changed after `hole update`). With [session tracking](#agent-sessions) the agent continues the session the sandbox
  was running when it can. The terminal widget is replaced, so the old output is gone. Force Stop during a
  restart only kills the old process; the restart goes on. A close request during a pending restart wins and closes
  the tab. When the new process cannot be started, the tab shows *Exited with code N* and a notification tells the
  user that the sandbox has stopped and the new Hole process could not be started.
- **Restart of an exited sandbox** (header toolbar or Apply; no confirmation; with the staged pill changes): there is
  no process to stop, so `hole start` runs again at once **in the same tab** with a new instance ID, the same mode and
  config, a freshly read shell environment and a fresh probe of Hole, exactly as above. While the new process is
  spawned the header shows *Restarting for N s* without *Force Stop* (there is no process to kill yet); a second
  Restart is ignored then (also a second click whose turn comes only after the sandbox runs again — it never stops it
  without the confirmation), and *Close* (closing the tab) wins: the tab closes and a process spawned meanwhile gets
  SIGINT. When the shell environment cannot be read or Hole cannot
  be used, the user is told and the tab stays exited. When the new process cannot be started, the tab stays at
  *Exited with code N* with the **old** exit code and the restart notification tells the user why. A sandbox that
  exited after a failed restart is restarted the same way.
- **IDE is closed**: the plugin sends SIGINT to the process group of every running sandbox and does **not** wait for
  shutdown, because no tab needs to be selected afterwards.
