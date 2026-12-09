# Caesuravo — Development Instructions

## Scope

- `PROJECT_REQUIREMENTS.md` is authoritative. Consult the relevant sections and honor the current task's scope. Update requirements when an approved product decision changes them.
- Prefer simple, maintainable implementations. Backward compatibility with Vayana, Narrata and earlier Caesuravo development builds is not required. Do not retain legacy migrations, identifiers or compatibility code solely for historical support.
- Preserve current required functionality, upstream attribution, licenses and Git history. Do not delete user data or reset the emulator without explicit approval.
- Avoid unrelated changes, speculative refactoring, dependency upgrades and new dependencies unless requested or necessary for the approved task.
- Never commit or push; the user handles Git operations.

## Efficiency

- Inspect only relevant files and callers. Reuse established findings instead of repeating broad audits.
- Make the smallest coherent change that satisfies the task. Avoid redundant analysis, repeated builds and verbose progress summaries.
- Resolve routine implementation details independently. Ask only when a material scope decision or destructive action requires approval.

## Verification

Use verification proportional to the change:

- Documentation: inspect the diff.
- UI/resources: relevant tests and build as needed.
- Isolated code changes: affected-module tests, including relevant regression coverage.
- Architecture, dependencies, storage, or milestone changes: full uncached unit suite and applicable APK/baseline-profile builds.

Do not weaken tests to obtain passing results. When running the full suite, count only current modules, exclude stale reports, and reconcile added/removed tests with the previous verified baseline. Run `git diff --check` after edits. Distinguish actual runtime verification from source inspection and build results.

## Reporting

For each implementation task, create a concise Markdown report in the project root using the requested filename (or a descriptive filename if none is specified). Include only:

- Material changes and decisions.
- Verification actually performed and results, including test counts when applicable.
- Remaining issues, risks or deferred work.

Do not restate the prompt, enumerate unchanged functionality, or claim unperformed verification. Keep temporary reports out of commits.
