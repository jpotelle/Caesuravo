# Caesuravo — Development Instructions

## Scope and efficiency

- Treat `PROJECT_REQUIREMENTS.md` as authoritative, but do not read it routinely. Consult only relevant sections when requirements are unclear or an approved decision changes them. Reuse context already available in the session.
- Inspect only affected files and callers. Expand investigation only when evidence warrants it. Do not repeat completed audits, tests or builds without cause.
- Make the smallest coherent change. Avoid unrelated refactoring, upgrades and new dependencies. Resolve routine implementation decisions independently.
- Read DEVELOPMENT_HANDOFF.md for current work. Preserve upgrade and restore compatibility from Caesuravo 0.1.0 onward. Preserve current required functionality, licenses, upstream attribution and Git history.
- Do not delete user data or reset the emulator without approval. For routine development, commit and push tested changes directly to `main` using fast-forward updates. Keep DEVELOPMENT_HANDOFF.md current. Use temporary branches for substantial or experimental changes and tag stable releases only with owner approval.

## Verification

- Documentation: inspect diff.
- Isolated fixes: targeted regression tests; build or runtime-check affected functionality as appropriate.
- Architectural, dependency, persistence and milestone changes: full uncached unit suite and applicable APK/baseline-profile builds.
- Check changed cross-component contracts, including manifests and Kotlin/JavaScript interfaces. Do not treat a successful build as proof of runtime behavior.
- Run `git diff --check`. Do not weaken tests. For full suites, count current modules only and reconcile changes against the last verified baseline.

## Reporting

Create a concise root-level Markdown report using the requested filename (or a descriptive filename). Include only material changes, actual verification results and unresolved risks. Distinguish runtime tests from source inspection. Do not restate instructions or list unchanged functionality. Keep temporary reports out of commits.
