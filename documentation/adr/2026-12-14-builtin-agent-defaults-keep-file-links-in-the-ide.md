---
title: Builtin agent defaults keep file links in the IDE — a Codex argument and a Claude Code variable passed through hole start --env
date: 2026-12-14
updated: 2026-12-16 12:00
status: accepted
kind: feature
issues: []
prs: [19]
areas: [src/main/java/io/github/lukashornych/hole/idea/hole, src/main/java/io/github/lukashornych/hole/idea/session, src/main/java/io/github/lukashornych/hole/idea/ui, src/test/resources/fake-hole, build.gradle.kts]
supersedes: []
superseded-by: []
relates: [2026-12-04-agent-sessions-tracked-through-a-hook-and-hole-settings-resolve, 2026-12-16-selection-and-files-go-to-the-agent-through-the-terminal]
---

# Builtin agent defaults keep file links in the IDE — a Codex argument and a Claude Code variable passed through hole start --env

The plugin starts Codex with `--no-alt-screen` and Claude Code with `CLAUDE_CODE_DISABLE_MOUSE_CLICKS=1`, so a click
on a file path in the terminal opens the file in an IDE editor tab instead of the agent's own side pane. The Codex
argument is a builtin agent argument (`HoleCommandBuilder.BUILTIN_AGENT_ARGS`). The Claude Code variable needed a new
Hole option, `hole start --env KEY=VALUE` (Hole 2.9.0, Hole PR #85), and goes into `BUILTIN_AGENT_ENV`. It is passed
only behind a version gate, and it is left out when the user's resolved settings define it.

## Why

Both agents moved to a full-screen TUI that turns on terminal mouse tracking. A click on a path is then handled by the
agent, which opens the file in its own side pane. In the IDE terminal (JediTerm, IntelliJ IDEA 2026.3.1) the click
reaches both the agent and the IDE's link handling, so the side pane opens next to the editor tab. The fix has to
keep each agent's useful full-screen features: the mouse wheel scrolling the conversation, and Claude Code's Focus
view.

### Previous state

The plugin passed the user's agent arguments as written and had no way to put a variable into the agent container.
Hole builds the container environment from the `environment` setting plus its own entries only. The environment of
the `hole start` process is used just to expand `$VAR` in those values. The only remedy was a manual `environment`
entry in the user's Hole settings, which every user would have to know about.

## Options considered

Claude Code options were measured in a PTY with a temporary config dir (Claude Code 2.1.337, rechecked on 2.1.346).
The outcomes were confirmed by the user in a sandbox.

### Option A — `CLAUDE_CODE_DISABLE_MOUSE_CLICKS=1` via `hole start --env` (chosen)

The variable switches Claude Code's mouse mode from `full` to `scroll`: `?1000h ?1006h` stay on, `?1002h/?1003h` go
off. It keeps the wheel, leaves clicks to the terminal and stops rendering paths as side-pane links.

- **Pros:** the wheel, Focus view and copying keep working, and links open in an IDE tab only. The plugin does not
  touch the user's settings. A per-start option is reusable for any future default.
- **Cons:** the variable is undocumented and was found in minified code, so it may change. The approach needs a new
  Hole option and a version gate.

### Option B — `claude --settings '{"env":{…}}'` from the plugin (declined)

- **Pros:** works with any Hole version.
- **Cons:** when `--settings` is given twice, the last one wins and they do not merge (measured). Session tracking
  already passes `--settings <hook folder>/claude-settings.json`.
- **Rejected because:** the variable would have to go into the hook file plus an inline fallback, and any `--settings`
  the user adds would silently drop it. Revisit if Hole ever stops offering `--env`.

### Option C — classic renderer: `tui: "default"`, `CLAUDE_CODE_DISABLE_ALTERNATE_SCREEN=1` or `CLAUDE_CODE_NO_FLICKER=0` (declined)

- **Rejected because:** Focus view needs the fullscreen renderer, and Claude Code says so when it is asked for.

### Option D — `CLAUDE_CODE_DISABLE_MOUSE=1` (declined)

- **Rejected because:** without mouse tracking, JediTerm turns the wheel into arrow keys in the alternate screen. The
  wheel then scrolls the prompt history ("scroll wheel is sending arrow keys").

### Option E — set the variable in the environment of the `hole start` process (declined)

- **Rejected because:** Hole does not forward it to the container, only the `environment` setting. A `"X": "$X"`
  entry would forward it, but that needs the same settings edit as writing the value directly.

### Option F — Shift+click (declined)

- **Rejected because:** Shift+click bypasses the agent, but the IDE then opens the file in a new window, not a tab.

For Codex only one viable path came up: `--no-alt-screen` (or `-c tui.alternate_screen="never"`) runs it inline,
without mouse tracking, and nothing of value is lost.

## Decision

**Chosen: Option A for Claude Code, `--no-alt-screen` for Codex.** Only Option A keeps both the wheel and Focus view,
and putting it into Hole avoids fighting session tracking over `--settings`. Hole decisions (Hole PR #85):

- `--env` wins over `environment`.
- It reaches the DinD sidecar like `environment` does.
- Values are literal, with no `$VAR` expansion, like command-line agent arguments.
- The variables Hole sets itself are rejected with an error.

Plugin decisions:

- The defaults are a code constant, not a plugin setting.
- **Opt-out:** a default is left out when the resolved settings' `environment` defines the key, so
  `"CLAUDE_CODE_DISABLE_MOUSE_CLICKS": "0"` turns it off. The Codex argument is skipped when the user already passes
  the same token.

## Key technical details

- **Entry points:** `HoleCommandBuilder.BUILTIN_AGENT_ARGS` / `BUILTIN_AGENT_ENV` / `builtinEnvironment(...)`.
  `SandboxSessionManager.agentEnvironment(...)` computes the list at start and restart, where `resolve` runs.
  `SandboxSession.Launch.agentEnvironment` carries it, so the duplicate-ID retry and the debug shell pass the same list.
  `FormChecks.settingsVariables` / `SandboxForm.previewEnvironment` make the command preview exact once the checks have
  resolved the settings.
- **Argument order:** `[--env K=V]... --instance-id ID -- [builtin args] user args [session hook args]`. Builtin
  arguments go first so that the user's arguments can follow them, and the hook arguments go last.
- **Gate:** `HoleCapability.supportsEnv()` (`HoleVersion.ENV` = 2.9.0). An older Hole fails the whole start with
  `unknown option '--env'`, so an unknown or older version never gets `--env`. Development builds count as new
  enough, as for `resolve`. A development build older than Hole PR #85 would therefore fail every Claude start.
- **Never pass `CLAUDE_CONFIG_DIR` or `CODEX_HOME` through `--env`.** Session tracking and Hole's host-side MCP
  handling read them from the settings, and `resolve` does not see `--env`.
- **`runIde` uses IntelliJ IDEA 2026.3** (`runIdeCurrent`, `-PrunIdeVersion`), not the 2025.2 build platform. In the
  2025.2 terminal, Claude Code's full-screen wheel does not work at all: Claude Code warns "upgrade to 2025.3+". Manual
  checks of agent behaviour there would mislead.

## Verification

- **Fake `hole`:** it accepts `--env` from 2.9.0 and validates it with Hole's messages.
  - `HoleCommandBuilderTest`: placement, debug shell, the Codex dedup, the Claude opt-out.
  - `HoleVersionTest`: the gate.
  - `SandboxSessionManagerTrackingTest`: start, restart, debug, an older Hole gets no `--env`, another agent or a
    settings key leaves the variable out.
  - `SandboxSessionTest`: retry keeps the list.
  - `FormChecksTest`, `SandboxFormTest`: preview.
  - `FakeHoleScriptTest`.
  - 635 tests in total, 0 failures (`LC_ALL=C.UTF-8`).
- **Real Hole:** `RealHoleBinaryTest.startKnowsEnvAndRejectsAVariableHoleSetsItself` checks `--env` against a real
  binary without a container engine.
- **Manual:** the user checked with Hole 2.9.0, Claude Code 2.1.346 and IntelliJ IDEA 2026.3.1 on macOS. The variable
  is in the container, a path click opens only an IDE tab, and the wheel scrolls the conversation.

## Consequences & open follow-ups

- **The variable is undocumented.** If a Claude Code release ignores or renames it, the side pane comes back. Recheck
  with the PTY probe (mouse modes `?1000h ?1006h` without `?1002h/?1003h`) when that happens.
- **Unexplained runIde difference.** In a fresh runIde sandbox of IntelliJ IDEA 2026.3 the side pane did not open even
  without the variable, while the user's main 2026.3.1 instance opens it. The cause was not found: JediTerm reworked
  its mouse handling in 2026.3 (`TerminalMouseListener.onMouseEvent`), and settings or Claude Code state may differ.
  Do not judge the need for the default from runIde alone.
- **Adding another default:** add it to `BUILTIN_AGENT_ENV`. A default that must work with Hole older than 2.9.0 has
  to use another route.

## Timeline

- **2026-12-08** — Codex `--no-alt-screen` merged (PR #19). Claude Code routes measured, `--env` planned for Hole.
- **2026-12-14** — `hole start --env` merged into Hole (PR #85) and released in Hole 2.9.0. Plugin part committed.
