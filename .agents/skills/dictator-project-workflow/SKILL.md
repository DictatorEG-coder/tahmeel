---
name: dictator-project-workflow
description: Reusable inspect-plan-implement-test-security workflow for any Dictator application or shared tooling repository.
---

# Dictator project workflow

Use this skill whenever planning, implementing, reviewing, or testing software in any Dictator project.

## Apply the shared toolkit

1. Identify the application repository and read its local `AGENTS.md`, if present.
2. Consult the central toolkit repository's `README.md`, `docs/TOOLING-STACK.md`, and relevant templates/skills.
3. Reuse tools already available in the current environment. Do not assume a tool is installed merely because it appears in the central toolkit.
4. Keep application code, dependencies, environment configuration, data, and secrets in that application's own repository/environment. The central toolkit stores reusable standards and workflows, not app-specific secrets or production data.

## Workflow

1. **Inspect:** establish the actual language, framework, entry points, data flows, dependencies, scripts, tests, and deployment context. Never infer a stack from the project name.
2. **Plan:** for meaningful changes, state the goal, non-goals, files likely to change, risks, and verification plan.
3. **Implement:** make the smallest maintainable and reversible change; follow local conventions and reuse existing dependencies.
4. **Test:** reproduce defects where practical; add/update focused tests; run relevant tests, lint, type checks, and build.
5. **Review security:** trace trust boundaries and authorization; validate scanner findings manually; test only owned or explicitly authorized targets.
6. **Report:** summarize changed files, checks actually run, results, limitations, and any manual action still required.

## Safety constraints

- Never expose secrets or place credentials in source control.
- Never test systems outside the owner's explicit authorization.
- Never run destructive or production-facing security tests by default.
- Do not install a new framework, database, or large dependency set without evidence it is needed.
- Do not claim a tool is installed merely because setup instructions or configuration examples are stored in a repository.
