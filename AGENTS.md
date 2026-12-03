# Tahmeel — agent and contributor instructions

This project follows the shared Dictator engineering standards in `Dictator_Tools-` and the local skill at `.agents/skills/dictator-project-workflow/SKILL.md`.

## Read first

1. `PROJECT_STATE.md` — current implementation state, release gates, and last stopping point.
2. `docs/SPEC.md` and `docs/DECISIONS.md` — product behavior and architecture decisions.
3. `speed-rules.md` — mandatory performance rules.
4. `CLAUDE.md` — stack-specific commands and constraints.
5. The shared `dictator-project-workflow` skill.

## Required workflow

For every meaningful change: **SPEC → PLAN → BUILD → TEST → REVIEW → SHIP**.

- Inspect the actual source, call paths, data flow, tests, and existing conventions before editing.
- State scope, non-goals, files likely to change, risks, and verification plan before implementation.
- Follow the smallest maintainable, reversible implementation.
- Run the relevant Python, Dart/Flutter, Kotlin/Android, and CI checks that the environment supports.
- Review security boundaries and manually validate findings.
- Update `PROJECT_STATE.md` and `docs/TEST_STATUS.md` whenever implementation or verification status materially changes.

## Tahmeel-specific invariants

- Preserve the Arabic RTL product experience and all existing working features. Do not redesign or remove behavior without explicit approval.
- Flutter presents the UI; Kotlin owns download state and SQLite; Python/yt-dlp performs extraction and download work through Chaquopy.
- Keep network work bounded: finite timeouts, bounded retries/backoff, cancellation, and clear failure states.
- Respect Android lifecycle/background limits, storage permissions, low-memory devices, and process-death recovery.
- Validate external URLs, remote manifests, APK hashes, package/version/certificate identity, and file paths.
- Apply `speed-rules.md`: indexed frequent queries, no N+1, no `SELECT *`, 20-item pagination where appropriate, and caching of slowly changing reference data.
- No private server, paid VPS, tracking, account requirement, or embedded credentials.
- Never publish an update APK until the original signing identity is verified. Never put signing secrets or GitHub tokens in source or APK.
- Never claim a build, test, device scenario, or release is verified unless its evidence exists.
- Security testing is limited to this owned repository and isolated test artifacts; no destructive or production-facing tests by default.
- Do not merge PRs, publish releases, replace signing material, or alter production resources without explicit user approval.

## Project state and release discipline

Keep the distinction between implemented, compiled, automated-tested, device-tested, and release-verified. A CI pass is not proof of real-site compatibility or physical-device behavior.
