# Review Tour — IntelliJ plugin

Kotlin plugin for the IntelliJ Platform that walks a developer through a Claude-generated
"review tour" of a code change, step by step along the execution flow.

The specs are the source of truth. Follow them exactly; do not invent features:
- Functional analysis: `docs/functional-analysis.pdf`
- Technical analysis: `docs/technical-analysis.pdf` (versions, components, tour JSON format)

If something must deviate from the technical analysis, stop and ask instead of silently deviating.

## Fixed choices (technical analysis §2)
- Kotlin 2.x, JVM toolchain 21; Kotlin stdlib provided by the platform (`kotlin.stdlib.default.dependency=false`).
- Gradle 9.x, IntelliJ Platform Gradle Plugin **2.20.1**.
- `platformVersion=2026.1`, `sinceBuild=261`, no `until-build`.
- Dependencies: bundled `Git4Idea`, `com.intellij.modules.platform`; kotlinx.serialization (JSON).
- UI: Swing + Kotlin UI DSL v2; no JCEF.
- Base package: `dev.dedycker.reviewtour`. Plugin id `dev.dedycker.reviewtour`, name "Review Tour".

## Layers and packages (technical analysis §5, §10)
Each layer only calls the one below.
- `core/` — TourModel, TourValidator, CoverageCalculator, StepAnchor, ReviewSession.
  **No IntelliJ UI/VFS code in core**; must be unit-testable without an IDE (it moves to a shared
  module later). Plain Kotlin + kotlinx.serialization only.
- `git/` — ScopeResolver, GitDiffService, SnapshotService, GitExcludeService (Git4Idea).
- `claude/` — ClaudeCliRunner, StreamJsonParser, Prompts, SkillInstaller.
- `storage/` — TourRepository, TourFileWatcher.
- `editor/`, `ui/`, `actions/`, `settings/` — IntelliJ UI.
- Resources: `skill/review-tour/SKILL.md`, `schema/tour.schema.json`, `messages/ReviewTourBundle.properties`.

## Conventions
- Tour files: `.review-tours/<id>.json`; review state in `<id>.state.json` (plugin-only, never
  written by Claude). Line ranges are 1-based, inclusive, on the **after** side.
- Normalise paths to `/` and line endings to LF in core; use `Document` line numbers, never byte offsets.
- Threading: git/Claude work on `Dispatchers.IO` in the injected project `CoroutineScope`; UI on
  `Dispatchers.EDT`; VFS reads in `readAction {}`; document changes in write commands.
- One `AnAction` per user command, registered in `plugin.xml` with default keymap.
- User-facing strings in `ReviewTourBundle`. All tour/prompt/commit text is English.
- Claude CLI parsing relies only on `type`, `subtype`, `result`, `session_id`, `is_error`,
  `permission_denials`; ignore unknown fields. `total_cost_usd` and `modelUsage` are read best-effort
  for the run summary (time · cost · model) and may be missing.
- Tests never call the real `claude`; use a fake `claude` script on PATH.

## Build & test
No `java` on PATH on this machine: set `JAVA_HOME` to a JDK 21 first, e.g. in Git Bash
`export JAVA_HOME=~/.jdks/amazon-corretto-21.0.11.10.1-windows-x64-jdk`.

- Build (incl. tests): `./gradlew build`
- All tests:           `./gradlew test`
- Single test class:   `./gradlew test --tests "dev.dedycker.reviewtour.core.TourValidatorTest"`
- Sandbox IDE:         `./gradlew runIde`
- Plugin verifier:     `./gradlew verifyPlugin`

Testing levels (technical analysis §10):
- Core: plain JUnit 5 (Jupiter), table-driven.
- git/: temporary repos created in the test (`git init`, commits, branches) under a temp dir.
- Platform: `BasePlatformTestCase` (JUnit 4 style, run through the vintage engine) with a light project.

## Workflow
- Work in small steps; after each step run `./gradlew build` and report the result before continuing.
- Do not commit unless asked.
