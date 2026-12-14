---
title: Agent sessions are tracked through a SessionStart hook, with the agent's folder found from hole settings resolve behind a version gate
date: 2026-12-04
updated: 2026-12-04 18:00
status: accepted
kind: feature
issues: []
prs: []
areas: [src/main/java/io/github/lukashornych/hole/idea/agent, src/main/java/io/github/lukashornych/hole/idea/hole, src/main/java/io/github/lukashornych/hole/idea/session, src/main/java/io/github/lukashornych/hole/idea/storage, src/main/java/io/github/lukashornych/hole/idea/ui, src/main/java/io/github/lukashornych/hole/idea/ui/settings, src/main/java/io/github/lukashornych/hole/idea/ui/network, src/main/java/io/github/lukashornych/hole/idea/ui/library, src/test/resources/fake-hole]
supersedes: []
superseded-by: []
relates: [2026-11-04-plugin-reads-shell-environment, 2026-11-05-day-to-day-settings-editable-in-the-gui, 2026-12-14-builtin-agent-defaults-keep-file-links-in-the-ide]
---

# Agent sessions are tracked through a SessionStart hook, with the agent's folder found from hole settings resolve behind a version gate

For Claude Code and Codex the plugin offers the project's sessions when a sandbox starts and lets a Restart continue
the session the sandbox was running. The agent's `SessionStart` hook reports the current session into a read-write
folder of each `hole start`; the host folder of the agent's sessions comes from `hole settings resolve` (Hole 2.8.0),
read with the plugin's own copy of Hole's path rules. `resolve` also reports settings errors before a tab opens, marks
Docker-in-Docker forced by the settings, and lists the profile's entries in the Network and Libraries windows. Every
path behaves as before with an older Hole, and session tracking is opt-in per agent.

## Why

A Restart (to apply settings, a staged pill, a changed library) ended the agent's conversation, and a new sandbox
always started a new one, although the agents keep their sessions on the host when Hole mounts their folder. Three
constraints made this non-obvious:

- **Nothing outside the agent knows the current session.** `/clear` and an in-agent `/resume` switch the session ID
  inside a running agent; Claude's `~/.claude/sessions/<pid>.json` is useless because Claude is PID 7 in every
  sandbox; Codex has no session ID option at all.
- **The sandbox sees only mounted folders, possibly remapped.** `files.include` may map another host folder to
  `~/.claude`, a profile may remap it, and `CLAUDE_CONFIG_DIR` / `CODEX_HOME` may move it. Offering sessions from the
  wrong folder ends in a failed resume (exit 1 of the agent, which becomes Hole's exit code).
- **Every agent run is a Hole start.** A resume that fails cannot be told apart from Hole failing (Docker not running,
  an unknown profile): both are a non-zero exit of `hole start`.

## Options considered

### The current session — a `SessionStart` hook (chosen) vs. a session ID pinned by the plugin

- **Hook (chosen):** Claude gets `--settings <file>` with only the hook (a settings layer, so the user's settings and
  hooks stay), Codex `-c hooks.SessionStart=[…]`. The hook appends its JSON input to `events.jsonl` in a folder
  mounted `--library <folder>:/tmp/hole-idea-session:rw`, one folder per attempt. It reports `startup`, `clear` (new
  ID) and `resume` (same ID). Verified through Hole 2.8.0 on macOS: Claude `startup` / `clear` / `resume`, Codex trust
  persisted after one review, `resume <id>` keeps the ID and reports `source: resume`.
- **Pinned `--session-id`:** **Rejected because** it is ambiguous after `/clear` (a new transcript with no link to
  the old one) and misses an in-agent `/resume`; inferring `/clear` from a newer transcript of the same project is
  ambiguous as soon as Claude on the host or another tab works there. Codex has no such option. Revisit if the agents
  expose the live session ID outside the process.
- **The agent's own picker / `--continue` on restart:** **Rejected because** Esc in the picker and `--continue`
  without a session both exit 1, so the sandbox would end instead of starting a new session.

### Codex sessions — rollout files (chosen) vs. SQLite

- **Rollout files (chosen):** line 1 of `sessions/YYYY/MM/DD/rollout-*.jsonl` is `session_meta` with `id` and `cwd`;
  the scan is bounded (50 sessions, 30 days, 2 000 files; 18 ms for 2 000 synthetic 120 KiB rollouts warm on Linux).
- **SQLite (`state_5.sqlite`):** **Rejected because** the platform's SQLite is `@ApiStatus.Internal`, `sqlite-jdbc`
  is a new 12 MB dependency, the `sqlite3` CLI is missing on Linux, and the DB runs in WAL mode, which a reader on
  the macOS host cannot coordinate with a writer in the container VM (`immutable=1` ignores the WAL). Revisit if
  Codex stops writing rollouts (they are "legacy local sessions" in its help) or starts compressing them
  (`.jsonl.zst` is read by Codex but skipped by the plugin).

### Codex hook trust — trust once (chosen) vs. `--dangerously-bypass-hook-trust`

- **Trust once (chosen):** Codex shows *Hooks need review* at the first start; trusting stores
  `[hooks.state."/<session-flags>/config.toml:session_start:0:0"] trusted_hash` in the mounted `config.toml`, and the
  next start runs the hook without a review. The consent dialog tells the user to expect it.
- **Bypass flag:** **Rejected because** it trusts every non-managed hook of the run, a repository's own `.codex` hooks
  too, inside a sandbox where Codex already runs without approvals. **Writing the trust entry** from the plugin was
  rejected too: it edits Codex's config and copies its hash format.

### The agent's host folder — `hole settings resolve` with plugin-side path rules (chosen) vs. folders in the plugin

- **`resolve` (chosen):** Hole prints the merged settings for the agent spec (profile chain applied, values as
  written); the plugin expands `$VAR`, `~`, relative paths and the override variable with `hole/HolePaths` (a port
  of Hole's `internal/hostenv`) and picks the mount in effect (`agent/AgentHome`).
- **Assume `~/.claude` / `~/.codex`, or folder settings in the plugin:** **Rejected because** a remap or a profile
  would offer sessions the sandbox cannot see, and duplicating Hole's settings in the plugin drifts. Revisit if Hole
  exposes the effective mounts itself.

### Detecting `resolve` — a version gate (chosen) vs. interpreting the error

- **Version gate (chosen):** `HoleVersion.RESOLVE` (2.8.0; development builds count) and
  `HoleCapability.supportsResolve()`; the probe cache keeps the version.
- **Calling `resolve` and reading the failure:** **Rejected because** an older Hole answers *invalid settings
  subcommand 'resolve'* with exit 1, the same code as invalid settings (Hole's README tells tools to check the
  version). A development build older than the command fails the start with Hole's message; accepted.

## Decision

Hook + rollout files + trust once + `resolve` with plugin-side path rules + version gate: each is the only option
that is exact (the hook follows `/clear`), needs no new dependency or internal API, and degrades to the old behaviour.
Agent and profile suggestions in the forms stay unvalidated (fixed built-ins, editable combos); the `agents` keys of
the settings files stopped being a source of agent names, because they only configure arguments.

## Key technical details

- Start flow: `session/SandboxSessionManager.startInBackground` — environment → probe → `resolve` (seam
  `TrackingServices.SettingsResolver`, `CliRunner` with **the environment of this start**) → `trackingForStart`
  (agent home, consent, argument conflicts, session popup) → spawn. A restart never asks and uses
  `ResumePolicy.CONTINUE`.
- The resume ID is decided **at the spawn** (`SandboxSession.resumeIdAfter`, `ResumeDecision`), because the next
  launch is built while the old process still runs. `processExited` reads the last hook event **before** deleting
  the attempt's folder; without an event the attempt's own resume ID counts (Codex reports a resumed session only
  with the first prompt).
- The hook command is byte-identical forever (`HoleCommandBuilder.SESSION_HOOK_COMMAND`, pinned by tests): Codex
  trusts it by hash and position, so any change makes every user review it again.
- `resolve` output and stderr can hold literal secrets: never logged; `ResolvedSettings.toString` prints no content;
  a JSON parse failure is reported with a fixed message (Gson's quotes content).
- The session folder is writable by the sandbox: only the last 64 KiB of `events.jsonl` are read, only a UUID reaches
  the agent's arguments, and a restart resumes it only when its transcript is a conversation of this project.

## Verification

- Fake `hole` (2.8.0 mode, `FAKE_HOLE_RESOLVE_JSON`, `FAKE_HOLE_SESSION_EVENT`): `SessionTrackingTest`,
  `SandboxSessionManagerTrackingTest`, `HoleSettingsResolveClientTest`, `FormChecksTest`; readers and rules:
  `ClaudeSessionsTest`, `CodexSessionsTest`, `AgentHomeTest`, `AgentArgsConflictTest`, `HolePathsTest` (the cases of
  Hole's `hostenv` tests), `SessionHookFolderTest`, `ResumeDecisionTest`. Full suite green on Linux, IntelliJ 2025.2
  (`LC_ALL=C.UTF-8`).
- Manual, before the implementation (Hole 2.8.0, macOS, Claude Code 2.1.33x, Codex 0.172.0): the hook through
  `--library …:rw` and `--settings <file>`, `--resume` / `resume <id>` through Hole, Codex trust kept across starts, a
  user's own `hooks.SessionStart` in `config.toml` added next to the plugin's without shifting its trust key. Linux
  with another UID not run.
- `RealHoleBinaryTest` has a `resolve` case (skipped below 2.8.0).

## Consequences & open follow-ups

- **A Hole-side failure of a resumed start drops the session**: when a resumed run exits non-zero by itself before its
  hook reported anything (Docker not running counts), the next Restart starts a new session. The session is still
  listed in the start dialog. Once the hook reported, the resume worked, and a later crash (OOM, a Docker restart)
  keeps the session. Not verified: that Claude rejects an unknown `--resume` ID before its `SessionStart` hook runs
  (if the hook ran first, such a failure would be retried once more by the next Restart).
- The Codex conflict check for a positional prompt is a heuristic: a prompt after a value-less flag is taken for its
  value; Codex then rejects the arguments, the tab exits, and the next Restart starts new.
- Claude folder names over 200 characters are matched by prefix and `cwd`, not by Claude's hash.
- The Network and Libraries windows read the IDE documents while `resolve` reads the disk; they only hint at unsaved
  changes. Git worktree links are still not listed in the Libraries window.
- Not verified: the hook folder on Linux with a container user of another UID; an in-agent `/resume`; two processes
  writing one transcript (a session open in two tabs is only marked, not prevented).

## Related work

- [2026-11-04-plugin-reads-shell-environment](2026-11-04-plugin-reads-shell-environment.md) — `resolve` runs with the
  environment that read produces, so `HOLE_SETTINGS_FILE` and `$VAR` match the start.
- [2026-11-05-day-to-day-settings-editable-in-the-gui](2026-11-05-day-to-day-settings-editable-in-the-gui.md) — the
  profile libraries it left unlisted are now listed read-only (with Hole 2.8.0).

## Timeline

- **2026-12-04** — hook transport verified through Hole 2.8.0 on macOS; implemented on `feat/agent-session-resume`
