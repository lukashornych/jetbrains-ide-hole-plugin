# Architectural decision records

Every change to the plugin whose reasoning has to outlive it leaves one record here explaining **what
was done, when, why, which alternatives were declined and why they lost, and what it relates to**. A
record replaces the plan it grew out of: plans describe intent that may never have shipped, records
describe what actually happened. Most changes do not need one — the bar defaults to no.

- **Writing one:** [`TEMPLATE.md`](TEMPLATE.md) — two shapes, point decision and campaign.
- **Rules** — when a record is required, which date it carries, what to keep and what to delete:
  `.claude/rules/adr.md`.
- **Starting new work?** Search here first. `rg -l "<package>" documentation/adr/` and read the
  **Consequences & open follow-ups** section of every hit — that is where the known traps and the
  deliberately-deferred work live.

## Conventions in one paragraph

A record is `YYYY-MM-DD-<slug>.md` in this folder — the date is when the decision was **accepted**,
normally the merge date of the implementing PR, so `ls` reads chronologically. When a line of work
produced several decisions *and* evidence worth keeping, it becomes `YYYY-MM-DD-<slug>/` with the
record at `README.md` and the evidence beside it — never more files than earn their place. Every
record opens with YAML front matter (`status`, `kind`, `issues`, `prs`, `areas`, `relates`,
`supersedes`), which is what makes this folder greppable — `rg -l "status: proposed"
documentation/adr/` — and the index below generated rather than hand-maintained.

## Index

Newest first. **Generated** by `scripts/generate-adr-index.sh` from each record's front matter — edit
the records, then re-run it; edits made directly to the table are overwritten. `--check` fails when
the table is stale, and the script also reports records with missing front-matter fields or a
filename date that disagrees with `date:`.

<!-- ADR-INDEX:START -->

| Date | Record | Kind | Status | Refs |
|------|--------|------|--------|------|
| 2026-12-16 | [Both Hole plugins are developed together through a per-repository twin skill that ports business behaviour, not code](2026-12-16-both-plugins-developed-together-through-the-twin-skill.md) | process | accepted | — |
| 2026-12-16 | [A selection or files go to the agent as an @ reference typed into the tab's terminal, from an intention, the context menus, the diff viewer and the selection toolbar](2026-12-16-selection-and-files-go-to-the-agent-through-the-terminal.md) | feature | accepted | — |
| 2026-12-14 | [Builtin agent defaults keep file links in the IDE — a Codex argument and a Claude Code variable passed through hole start --env](2026-12-14-builtin-agent-defaults-keep-file-links-in-the-ide.md) | feature | accepted | PR #19 |
| 2026-12-04 | [Agent sessions are tracked through a SessionStart hook, with the agent's folder found from hole settings resolve behind a version gate](2026-12-04-agent-sessions-tracked-through-a-hook-and-hole-settings-resolve.md) | feature | accepted | — |
| 2026-12-01 | [A favourite may store a project path; otherwise the location popup always opens, with an External section](2026-12-01-favourite-may-store-a-project-path.md) | feature | accepted | — |
| 2026-11-12 | [Paths the agent wraps itself are joined by state kept in the path filter, linking only the continuation](2026-11-12-wrapped-paths-joined-by-filter-state.md) | fix | accepted | — |
| 2026-11-11 | [The plugin interprets OSC 52 clipboard writes from the sandbox output itself, always on, never answering reads](2026-11-11-plugin-interprets-osc52-clipboard-writes.md) | feature | accepted | — |
| 2026-11-05 | [The Network window reads, saves and removes its entries in the global and project settings files by editing the JSON itself](2026-11-05-network-entries-saved-to-settings-by-the-plugin.md) | feature | proposed | — |
| 2026-11-05 | [Sandbox tabs are shown side by side through the platform's tool window split, with one listener per tab](2026-11-05-tool-window-panes-use-the-platform-split.md) | feature | proposed | — |
| 2026-11-05 | [Common day-to-day settings may be edited in the GUI, each through a narrow editor of one top-level key; libraries are the second](2026-11-05-day-to-day-settings-editable-in-the-gui.md) | feature | proposed | — |
| 2026-11-04 | [The plugin reads the user's login-shell environment itself before every start, and does not start without it](2026-11-04-plugin-reads-shell-environment.md) | fix | proposed | — |
| 2026-10-28 | [Favourites store no project path; the project root or a git worktree is chosen at start](2026-10-28-favourite-project-path-chosen-at-start.md) | feature | superseded | — |

<!-- ADR-INDEX:END -->
