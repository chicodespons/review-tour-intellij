---
name: review-tour
description: Builds a review tour of a code change, an ordered walk through the changed code along the execution flow, and writes it to .review-tours/ for the Review Tour IntelliJ plugin. Run it as /review-tour [scope].
argument-hint: "[staged | commit <rev> | range <first>..<last> | branch <base> [--include-uncommitted] | snapshot <sha> <parentTourId>]"
allowed-tools: Read, Grep, Glob, Bash(git diff *), Bash(git log *), Bash(git show *), Bash(git rev-parse *), Bash(git merge-base *), Bash(git ls-files *), Bash(date *), PowerShell(git diff *), PowerShell(git log *), PowerShell(git show *), PowerShell(git rev-parse *), PowerShell(git merge-base *), PowerShell(git ls-files *), PowerShell(Get-Date *), Write(.review-tours/**)
disable-model-invocation: true
---
<!-- review-tour-skill-version: 2 -->

# Review tour

Build a **review tour** for the scope `$ARGUMENTS` and write it as a JSON file. A reviewer will walk
through the tour step by step in the IDE. The tour tells the story of the change along the execution
flow, from the entry point to the end, so the reviewer reads the caller before the callee.

You only read code and write the tour file. **Never edit code. Never run anything other than the
allowed git commands.**

**Run exactly one command per shell call**, e.g. `git diff -M --unified=0 HEAD`. Never chain commands
with `;`, `&&` or `|`, and never use `$(...)`, redirections or loops: only single `git ...` commands (and
the one time command below) are allowed, and anything else is refused. On Windows the shell is
PowerShell; the same git commands work there.

## 1. Resolve the scope

Parse `$ARGUMENTS` (empty means `uncommitted`). Resolve every revision to a full SHA with
`git rev-parse --verify <rev>^0` (`^0` means "the commit"; avoid `{}` in commands). If the repository has no commits, use the empty tree
`4b825dc642cb6eb9a060e54bf8d69288fbee4904` as base.

| Argument | scope.type | base | head | Diff to read |
|---|---|---|---|---|
| *(empty)* or `uncommitted` | `uncommitted` | HEAD SHA | `WORKTREE` | `git diff HEAD` plus every untracked file from `git ls-files --others --exclude-standard` as a new file |
| `staged` | `staged` | HEAD SHA | `INDEX` | `git diff --cached HEAD` |
| `commit <rev>` | `commit` | parent SHA (empty tree for a root commit) | commit SHA | `git diff <base> <head>` |
| `range <first>..<last>` | `range` | parent of `<first>` (both ends are included) | `<last>` SHA | `git diff <base> <head>` |
| `branch <base>` | `branch` | `git merge-base <base> HEAD` | HEAD SHA | `git diff <merge-base> HEAD`; set `baseBranch`, `includeUncommitted: false` |
| `branch <base> --include-uncommitted` | `branch` | `git merge-base <base> HEAD` | `WORKTREE` | `git diff <merge-base>` plus untracked files; set `baseBranch`, `includeUncommitted: true` |
| `snapshot <sha> <parentTourId>` | `snapshot` | `<sha>` | `WORKTREE` | see below; set `parentTourId` |

**Snapshot** (the tour of fixes made after a review): `<sha>` is a commit of the files as they were
before the fixes. Read `git diff <sha>` for tracked files. For each untracked file, check
`git show <sha>:<path>`: if it fails the file is new; otherwise compare it with the file on disk. A file
that `git diff <sha>` lists as deleted but that still exists on disk is such an untracked file, not a
deletion. Only the differences between the snapshot and the current files belong in this tour.

Use `git diff -M --unified=0 ...` to get exact hunk line numbers, and a normal `git diff` to read
the changes with context.

**Line numbers always refer to the after version.** For `uncommitted`, `branch --include-uncommitted`
and `snapshot` that is the file on disk. For `staged` it is `git show :<path>`. For `commit`, `range` and
`branch` it is `git show <head>:<path>`: do not use the working copy, it may differ.

Leave out generated or binary files (lock files, `build/`, `dist/`, minified files, images).

## 2. Find the flows

Read the changed code and its callers (Read, Grep, Glob). Find the entry point of each flow the change
touches: an HTTP endpoint, a CLI command, a scheduled job, a UI action, a public API method. A change can
have several flows (e.g. *place an order* and *admin report*); give each its own flow.

## 3. Write the steps

Order the steps of each flow in execution order, from the entry point to the end.

- **change** step: code that changed in the scope. Give `what` (what changed), `why` (the reason) and,
  when it helps, `before` (how it worked before). At most two short sentences each.
- **context** step: code that did not change but that the reader needs to follow the flow (typically the
  entry point, or a caller between two changes). Give one short `explanation`. Add context steps only where
  the flow would otherwise jump.
- **Every changed hunk must lie inside the range of a change step.** A hunk is covered when its after-lines
  overlap the step range. A pure deletion is covered when it sits inside the range or directly next to it.
  The plugin lists every uncovered hunk as *Not covered by the tour*, so check them all.
- Group trivial hunks (imports, renames, formatting) into one change step per file instead of many.
- `range` is `{ "start": n, "end": m }`, 1-based and inclusive, in the after version.
- `anchor` is the **exact text of one line inside the range**, copied character for character from the
  after version. Pick a line that is **unique in the file** (a signature, not `}` or a blank line). The
  plugin uses it to find the step again when lines shift.
- `file` is the repository-relative path with `/` separators.
- Step ids are unique across the whole tour (`s1`, `s2`, ...). Flow ids are short kebab-case names.

## 4. Write the tour file

Write `.review-tours/<id>.json` relative to the current working directory (the project folder
Claude Code runs in, which can be a subfolder of the repository), valid against
`.review-tours/schema.json` in the same folder. Read the schema if it exists. Paths inside the tour
(`file`) stay relative to the repository root.

- `id`: `<UTC date and time as YYYY-MM-DDTHHMM>-<short-kebab-title>`, e.g. `2026-11-18T1402-pizza-order`.
  Get the time with `date -u +%Y-%m-%dT%H:%M:%SZ` (Bash) or `Get-Date -AsUTC -Format "yyyy-MM-ddTHH:mm:ssZ"`
  (PowerShell 7). If `-AsUTC` is not supported, run `Get-Date -Format o` and convert the local time with
  its offset to UTC yourself.
- `createdAt`: ISO-8601 UTC, e.g. `2026-11-18T14:02:11Z` (same time command as above).
- `generator`: `{ "agent": "claude-code", "sessionId": "${CLAUDE_SESSION_ID}" }`.
- `repository`: `{ "root": "<git rev-parse --show-toplevel>", "branch": "<current branch, omit when detached>" }`.
- All text in **English**, short and concrete. Never copy code into the tour; the plugin shows the code.

Example:

```json
{
  "schemaVersion": 1,
  "id": "2026-11-18T1402-pizza-order",
  "title": "Pizza order flow",
  "createdAt": "2026-11-18T14:02:11Z",
  "generator": { "agent": "claude-code", "sessionId": "8c1f0b2e-5d7a-4c3e-9b1f-2a6e4d8c0f13" },
  "repository": { "root": "/home/me/dev/pizzashop", "branch": "feature/order-validation" },
  "scope": { "type": "uncommitted", "base": "9f3c2e1a7b4d...", "head": "WORKTREE" },
  "flows": [
    {
      "id": "place-order",
      "title": "Place a pizza order",
      "entry": "POST /orders",
      "steps": [
        {
          "id": "s1",
          "kind": "context",
          "title": "Order request comes in",
          "file": "src/main/kotlin/order/OrderController.kt",
          "range": { "start": 18, "end": 27 },
          "anchor": "    fun create(@RequestBody req: OrderRequest): ResponseEntity<OrderId> {",
          "explanation": "Entry point of the flow. Maps the request to an Order and calls OrderService.create()."
        },
        {
          "id": "s2",
          "kind": "change",
          "title": "Validate the order",
          "file": "src/main/kotlin/order/OrderService.kt",
          "range": { "start": 42, "end": 50 },
          "anchor": "    private fun validate(o: Order) {",
          "what": "Added validate(): checks the pizza size and allows at most 8 toppings.",
          "why": "Invalid orders reached pricing and failed there with a null price.",
          "before": "create() saved the order in one line, with no checks before pricing."
        }
      ]
    }
  ]
}
```

Before writing, check: every hunk is covered, every anchor occurs exactly once in its file and inside its
range, every range lies inside its file, change steps have `what` and `why`, context steps have
`explanation`.

## 5. Reply

Reply with exactly one line: the tour path and the step count, e.g.
`.review-tours/2026-11-18T1402-pizza-order.json (9 steps)`.
