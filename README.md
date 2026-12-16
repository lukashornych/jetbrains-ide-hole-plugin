# Hole plugin for JetBrains IDEs

![A Claude Code sandbox running in the Hole tool window](documentation/user/assets/sandbox-screen.png)

<table>
  <tr>
    <td width="50%"><img src="documentation/user/assets/main-screen.png" alt="The Hole tool window with no sandbox running, listing favourites"></td>
    <td width="50%"><img src="documentation/user/assets/favourites-screen.png" alt="The Edit Favourites dialog"></td>
  </tr>
  <tr>
    <td align="center"><em>Start page with favourites</em></td>
    <td align="center"><em>Sandbox options and favourites</em></td>
  </tr>
</table>

Start, manage and switch between [Hole](https://github.com/lukashornych/hole) sandboxes directly from IntelliJ IDEA
and other JetBrains IDEs.

## What is it and why?

[Hole](https://github.com/lukashornych/hole) runs AI agents — Claude Code, Gemini CLI, Codex CLI or your own — in
isolated Docker sandboxes, with network access limited to what you allow and project files mounted with
exclusions. It is a CLI tool: you start a sandbox with `hole start claude .` in a terminal.

Doing that from the IDE's Terminal works, but it is clumsy: you retype flags, juggle several terminal tabs for
several agents, cannot tell at a glance which sandbox runs where, and have to remember Hole commands to look at the
network policy. This plugin gives Hole a home in the IDE:

- a **Hole tool window** where each tab is one running sandbox with a real terminal, titled by what the agent is
  working on,
- a **New Sandbox** dialog with every `hole start` option and a live command preview,
- **favourites** — saved sandbox configurations for this project or all projects, one click to start,
- a **sandbox header** with the project, sandbox information (the instance), the network mode (restricted or
  unrestricted) and Docker-in-Docker — click either pill to stage the toggled value, then *Apply* restarts the sandbox
  with all staged changes at once — plus *Restart* (also of a sandbox whose start failed), *Network…*, *Libraries…* and
  a gear with the settings files,
- a **Network** window to allow blocked domains while the sandbox runs (`hole modify` with a GUI), optionally saving
  them to the global or project settings file as well (and removing them from there again),
- a **Libraries** window to add, change or remove the libraries (extra mounted directories) of the global or project
  settings file, with a restart offer to apply them,
- **image paste** — paste a screenshot into the agent with `Cmd+V` / `Ctrl+V`, although the sandbox cannot read
  your clipboard,
- **agent sessions** — for Claude Code and Codex, the start offers the sessions of the project to continue, and
  *Restart* continues the session the sandbox was running (opt-in per agent, Hole 2.8.0 or newer),
- **send a selection or files to the agent** — `⌥↵` / `Alt+Enter` on selected lines offers *Hole: Send Selection to
  Sandbox…*, and *Send to Hole…* in the context menus of the editor, an editor tab and the Project view — also in the
  diff viewer and the Changes view — sends lines, files or folders; a short dialog adds a note and types
  `@path:lines` with it into a running agent; while an agent runs, the IDE's floating selection toolbar has a Hole
  button for the same,
- **copy to the clipboard** — `/copy` in Claude Code (and other programs that copy through OSC 52) puts the text into
  your clipboard,
- clickable file paths in the agent's output, also when the agent wraps a long path over two lines or in a table
  (Codex is started with `--no-alt-screen` and, with Hole 2.9.0 or newer, Claude Code with
  `CLAUDE_CODE_DISABLE_MOUSE_CLICKS=1`, so their file links open in the IDE instead of their own side pane), and
  clean stopping of sandboxes when a tab or the IDE closes.

The plugin does not replace Hole or change how it isolates the agent: it runs `hole` exactly as you would, and
Hole's settings files remain the place to configure sandboxes — only a few day-to-day settings (allowed domains,
libraries) can also be changed from the IDE, and those edits keep everything else in the file as it is.

## Requirements

- IntelliJ IDEA 2025.2 or newer, or another JetBrains IDE built on the same platform (with the bundled Terminal
  plugin)
- [Hole](https://github.com/lukashornych/hole#installation) **2.6.0 or newer** and what it needs (`docker` or
  `podman` with compose); **2.8.0 or newer** for agent sessions and for Hole's settings errors before a tab opens;
  **2.9.0 or newer** for Claude Code file links opening only in the IDE (with an older Hole, set
  `"environment": {"CLAUDE_CODE_DISABLE_MOUSE_CLICKS": "1"}` in the Hole settings yourself)
- an IDE running on macOS or Linux — the plugin signals Unix process groups and does not support IDEs on Windows

## Installation

The plugin is not on the JetBrains Marketplace yet.

1. Download `jetbrains-ide-hole-plugin-<version>.zip` from the latest
   [GitHub release](https://github.com/lukashornych/jetbrains-ide-hole-plugin/releases).
2. In the IDE, open *Settings › Plugins*, click ⚙ and choose *Install Plugin from Disk…*, then select the ZIP.

The plugin finds `hole` on the `PATH` of your shell or in `~/.local/bin`. If it is somewhere else, set its path in
*Settings › Tools › Hole*.

## Usage

Open the **Hole** tool window at the bottom of the IDE and click *New Sandbox…* (or `+` in the tab strip, then
*New Sandbox…*). Pick the agent, an optional profile and the project path — `.` is the IDE project, and git worktrees
of the project are offered in the dropdown — tick the sandbox options you need and press *Start*. *Start in Debug
Shell* opens a shell in the sandbox instead of the agent.

*Save as Favourite…* stores the configuration; favourites appear on the tool window's start page and in the popup
of `+` (Shift+click starts one in Debug Shell, in both places). A favourite may store a project path and then always
starts there; without one, a short list asks where to start: the IDE project, one of its git worktrees, or a folder
outside the project (*Open External Folder…* and the ten most recent external folders). Project favourites are stored
in `.idea/hole.xml`, so they can be shared through version control.

To watch several sandboxes at once, split the tool window: right-click a tab and choose *Split Right* or
*Split Down*, or drag a tab to an edge of the window. Each pane has its own `+`, and a new sandbox opens in the pane
whose `+` you clicked.

Closing a tab stops its sandbox. When Hole fails to start, the tab stays open with Hole's output, so you can read the
error.

### Sending code to the agent

Select lines in an editor and press `⌥↵` / `Alt+Enter`, then *Hole: Send Selection to Sandbox…*; or right-click files
and folders in the Project view, an editor tab or the editor and choose *Send to Hole…*. The *Send to Agent* dialog
shows the reference (`@src/Main.java:12-18`, relative to the sandbox's project), lets you pick a running agent and add
a note, and *Send* (`⌘↵` / `Ctrl+Enter`) types both into the agent's input and submits them. Text you had already typed
in the agent's input goes out together with the note. A file outside the project is referenced by its path on your
machine, which the agent can open only when a library mounts it at the same path.

While an agent runs, the small toolbar the IDE floats over selected text (in Java, Kotlin, Markdown and the other
languages that have one) also has a Hole button that does the same. *Customize…* in that toolbar's menu removes it.

*Send to Hole…* also works in a diff and in the Changes view of the Commit tool window, for what is a file on your disk
now: the local side of a diff (in the unified viewer, the selected lines that exist in the file) and the changed files.
A revision shown in a diff — the base side, a commit from the Git log — is not sent; the entry is greyed out there.

### Agent sessions

With Hole 2.8.0 or newer, the plugin can track the sessions of **Claude Code** and **Codex**: a start offers the
project's recent sessions to continue (a popup with *New Session* and the sessions), and *Restart* continues the session the sandbox was
running, also after `/clear`. It asks once per agent whether it may (*Settings › Tools › Hole* changes it), because it
reads the agent's session files and adds a `SessionStart` hook that reports the current session; Codex asks you once
to trust that hook.

Sessions survive a sandbox only when Hole mounts the agent's folder from your machine, so add it to your Hole
settings (`~/.hole/settings.json`):

```json
{
  "files": {
    "include": {
      "~/.claude": "~/.claude",
      "~/.codex": "~/.codex"
    }
  }
}
```

The plugin finds the folder from the settings Hole resolves (`hole settings resolve`), so a profile that mounts a
different folder works too. Without such a mount nothing is tracked and the sandbox starts as before.

### Shell environment

Hole runs with the environment of your login shell, so variables from `~/.zshrc` or `~/.bash_profile` (e.g. a
`$PROJECT_PATH` referenced in Hole's settings) reach the sandbox. The plugin reads it before every start, so changes
to your shell profile apply to the next sandbox without restarting the IDE.

If a start shows *Could not read the environment of your shell*, your shell profile failed, or did not finish within
10 seconds — typically because it waits for input or attaches tmux/zellij. The plugin sets
`INTELLIJ_ENVIRONMENT_READER=true` while reading, like the IDE itself does, so you can skip such parts:

```sh
if [ -z "$INTELLIJ_ENVIRONMENT_READER" ]; then
    # interactive-only setup, e.g. tmux auto-attach
fi
```

The full behaviour is described in the [specification](documentation/developer/specification.md).

## Contributing

Contributions are welcome — bug reports, ideas and pull requests alike. Pplease open an issue first so we can agree on the approach.

- **Developer documentation** starts at [documentation/developer/index.md](documentation/developer/index.md): how
  to build and test, the architecture, conventions and recipes for common changes.
- **Build and test:** `./gradlew test` runs all tests against a fake `hole` script — no Docker needed.
  `./gradlew runIde` starts an IDE with the plugin for trying it out.
- **Branches:** `dev` is the development branch; create your branch from `dev` and open the pull request against
  it. `main` holds released versions only — every push to it publishes a release.
- **Commits** follow [conventional commits](https://www.conventionalcommits.org/) (`feat: …`, `fix: …`), because the
  release version is derived from them.
- **Every bug fix comes with a regression test**, and behaviour changes update the
  [specification](documentation/developer/specification.md).
- Decisions whose reasoning must outlive the change are recorded in [documentation/adr](documentation/adr/README.md).

## License

Licensed under the [Apache License 2.0](LICENSE), like [Hole](https://github.com/lukashornych/hole).
