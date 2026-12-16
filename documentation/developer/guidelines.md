# Guidelines

## Toolchain

- **Java 21** (Gradle toolchain; `options.release = 21`), **Gradle** with the IntelliJ Platform Gradle Plugin 2.x.
- **Target platform:** IntelliJ IDEA 2025.2 and newer (`sinceBuild = 252`, no upper bound), so the plugin keeps
  working in new IDE releases without a re-release. Compatibility is checked by `./gradlew verifyPlugin` and by
  running the tests with `-PplatformVersion` (see [development](development.md#testing-against-other-ide-versions)).
- **Supported Hole:** 2.6.0 or newer. A feature that needs a newer Hole raises `HoleVersion.MINIMUM`, the version in
  the README and the specification, in the same change — unless the feature can be off with an older Hole: then it
  gets its own version gate in `HoleVersion` and `HoleCapability` (like `RESOLVE`, 2.8.0, for session tracking and the
  other `hole settings resolve` consumers, or `ENV`, 2.9.0, for `hole start --env`), and every path behaves as
  before below it.

### Dependencies

No new runtime dependencies. The plugin ships as a small ZIP and uses what the IntelliJ Platform and the bundled
Terminal plugin already provide (pty4j, jediterm, the JSON and UI libraries of the platform). Lombok is a
compile-time-only dependency. Before adding a test dependency, check whether the platform test framework or a small
helper in `testutil/` does the job.

### Platform API

Only public, stable platform API: **no internal, experimental or deprecated APIs**. `./gradlew verifyPlugin` must
report *Compatible* with no deprecated or internal API usages for every recommended IDE. When an API differs between
supported IDE versions, pick the one that works on all of them (see `HoleTtyConnector` for an example) and say why
in the class Javadoc.

**The one known exception** is the tool window split opt-in, `HoleToolWindowFactory.allowTabSplitting`: no stable API
covers every supported IDE, so it sets the `ToolWindowContentUi.ALLOW_DND_FOR_TABS` client property (deprecated from
2025.3, the only way in 2025.2) and calls `ToolWindow.setTabsSplittingAllowed(true)` (`@ApiStatus.Experimental`, the
only way from 2026.1, called reflectively because 2025.2 lacks it). The method is marked `@ApiStatus.Experimental`.
`verifyPlugin` reports the deprecated key on 2025.3+; that warning is expected, any other one is not. Never add a
second exception without a record in `documentation/adr/`.

An optional descriptor (`<depends optional="true" config-file=…>`, e.g. `hole-vcs.xml` on `com.intellij.modules.vcs`)
holds group references only, or (`hole-markdown.xml` on `org.intellij.plugins.markdown`) a plugin class that names
the other plugin's groups by id and none of its classes. No class reachable from the main descriptor may use a class
of an optional module (for VCS e.g. `VcsDataKeys`): in 2026.3 *Version Control* is a plugin that can be disabled, and
the class would then fail to load. Read what such a menu offers through `CommonDataKeys` instead. A Markdown class
would also need a `bundledPlugin` line in the build.

The floating selection toolbars are joined at run time (`SelectionToolbarGroups`), not with `<add-to-group>`: their
group ids differ between IDE versions (`Floating.CodeToolbar.Extensions` exists only from 2026.3), and an
`<add-to-group>` on a missing group is an error attributed to the plugin at every start. The customizers implement the
clean `DynamicActionConfigurationCustomizer` (EP `dynamicActionConfigurationCustomizer`), never the internal
`ActionConfigurationCustomizer`. They run inside the `ActionManager`'s constructor, so they use only the manager they
are handed and the `add`/`remove` overloads that take it, and ask a group by child ids (a group may hold a stub).

## Java conventions

- Modern Java: records for value types, `final` classes unless designed for extension, `final` local variables,
  `this.` for fields — follow the surrounding code.
- **Lombok** for boilerplate; **constructor injection** only. Services take their collaborators in a constructor
  (tests use it) and offer a no-arg or `Project` constructor for the platform plus a static `getInstance()`.
- Annotate parameters and return values with `@NotNull` / `@Nullable` (JetBrains annotations). **Code
  instrumentation is on**: `@NotNull` parameters are checked at runtime, so a `null` from persisted state would throw
  in a model record. Null handling of persisted state therefore belongs in the `storage` beans, which convert to
  model records with defaults.
- Model records are immutable; collections in them are copied with `List.copyOf` and friends.
- Commands are argument lists built by `HoleCommandBuilder`, never shell strings.
- Blocking methods say so in their Javadoc ("Blocking; call off the EDT"). Never run a process or touch the file
  system on the EDT.

### Comments and Javadoc

Every class gets a Javadoc describing its purpose; business logic gets method Javadoc. Javadoc and comments explain
constraints and non-obvious reasons — a Hole contract, a platform quirk, why the obvious alternative does not work —
not what the next line plainly does.

Keep the source free of plan-level commentary: no phases, task numbers or references to implementation plans,
analyses or other working notes that are not committed. Extended documentation belongs in
`documentation/developer/`; reasoning behind decisions in [ADRs](../adr/README.md).

## Non-negotiable rules

- **Never log** the process environment, settings file contents or full `hole start` command lines — agent arguments
  may hold API keys. `CliException` messages name the command and exit code, never the environment. Commands that
  carry no secrets (e.g. `hole modify` with domain entries) may be logged. Error logs must include actionable
  context (instance ID, project path, exit code).
- **Hole is the source of truth.** Ask Hole through its machine-readable CLI; never read Hole's internal files,
  compute its settings paths or parse its human-readable output. See [architecture](architecture.md#principles).
- **Stop sandboxes through the process group** of `hole start` (SIGINT, SIGKILL for Force Stop) — never the process
  tree, never `0x03` written to the pty. See [architecture](architecture.md#stopping-signals-to-the-process-group).
- **No generic GUI for Hole's settings content; day-to-day settings may get a narrow editor.** Hole's settings keys
  change often, so the plugin links to the files, lets Hole create them and never offers a general settings editor.
  A common, day-to-day setting may be changed in the GUI when it is curated, top-level and gets a narrow editor of its
  own — today the Network window's `network.allow` / `network.hostGatewayDomains` entries (`hole.SettingsEntries`)
  and the Libraries window's `libraries` (`hole.SettingsLibraries`). Such an editor changes only its key: Hole names
  the file (`hole settings get|create`), unknown keys and the rest of the document are kept (two-space indent, key
  order, untouched entries in their form), `profiles` is never touched, and the edit goes through the IDE document
  (`ui.settings.SettingsDocuments`). Everything else is edited in the file. Adding another setting is a decision: say why it
  is day-to-day and record it (see the [ADR](../adr/2026-11-05-day-to-day-settings-editable-in-the-gui.md)).
- **Behaviour changes update the [specification](specification.md)** in the same change.

## Testing

- **TDD where possible.** Every bug fix comes with a regression test.
- **Prefer integration tests against the fake `hole` script over mocks.** Extend the script when a test needs new
  Hole behaviour, and run `RealHoleBinaryTest` against a real Hole when the plugin starts using a new command or
  option. See [development](development.md#tests).
- Keep logic Swing-free so it can be tested with plain JUnit; use `BasePlatformTestCase` only where the platform is
  really needed.
- Test data must be anonymised: no real user paths, user names or customer project names.
- Nothing may write into a temporary directory while the test deletes it. A `BasePlatformTestCase` that writes files
  through the VFS (directly, not through `SettingsDocuments`, which waits for the disk) refreshes them before
  `tearDown` deletes them, because IntelliJ IDEA 2026.2+ writes them later (see
  [architecture — threading](architecture.md#threading)); a session test waits for the poller's executor, its
  background executor and every `hole start` process (`SandboxSessionTest`) before JUnit deletes its `@TempDir`.

## Sibling plugin

The IntelliJ plugin (`jetbrains-ide-hole-plugin`) and the OpenIDEA plugin (`openidea-hole-plugin`) implement the same
behaviour and share no code. Every feature or fix is considered for both:

- **Specification.** Both `specification.md` keep the same chapters and the same shared text. A paragraph that holds
  for one plugin only is followed by a platform note (`> **IntelliJ:** …` / `> **OpenIDEA:** …`). A section that only
  compensates for something the other IDE does natively (a *platform-only* section) names that reason in its first
  note and has no counterpart in the other specification.
- **Parity ledger.** [parity](parity.md), identical in both repositories, lists every difference: business behaviour
  still `missing` on one side (to port), behaviour the other IDE provides `native`ly, and what a platform makes
  `impossible`. A change that adds or removes such a difference updates both copies in the same change.
- **The `twin` skill** (`.claude/skills/twin/`, identical in both repositories) carries the business change — the
  specification, the reasoning, the intent; never a code diff — into the sibling: `/twin analyze`, `/twin plan`,
  `/twin port`, `/twin implement`, `/twin status`. An analysis is mirrored as an analysis, a plan as a plan, a finished
  change as analysis + plan; implementation follows only an approved plan. Whoever edits the skill copies it to the
  sibling.
- **Sandbox.** Both repositories mount each other read-write. Building and testing the sibling needs its toolchain:
  start the sandbox with the `twin` Hole profile of `.hole/settings.json` (`hole start claude:twin .`), which adds the
  sibling's dependencies, setup hooks (referenced from the sibling, not copied) and network hosts. Its copied
  `dependencies` and `network.allow` must follow the sibling's base settings; `/twin status` reports drift.
- **Commits.** A change made for both plugins carries the trailer `Parity: <slug>` in both repositories; a port adds
  `Ported-From: <repository>@<sha>`.

## Git workflow

- `main`: released versions only — every push to `main` triggers the release workflow and publishes a GitHub
  release.
- `dev`: current development, the target of pull requests and feature branches; every push and pull request is
  verified by the `Dev` workflow (tests and plugin build).
- Feature branches are created from `dev`.
- Use [conventional commits](https://www.conventionalcommits.org/) — release versioning depends on it:
  `feat:` bumps the minor version, a `!` after the type (`feat!:`) or `BREAKING CHANGE` bumps the major version,
  everything else the patch version. See [build & release](build-and-release.md#versioning).
- Pull requests are labelled (`feature`, `enhancement`, `fix`, `bug`, …) so release notes group them.
