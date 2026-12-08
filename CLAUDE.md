# ColPool — Claude operating guide

ColPool is a native Android app (Kotlin) on Firebase (Auth, Firestore, Cloud Functions in TypeScript) that lets California Baptist University commuters host and join recurring round-trip carpools ("ride series"). Core rule: **the client reads, the backend writes.**

This file is the operating guide for every session. It points to the detailed docs; it does not repeat them.

## 1. Sources of truth

| Question | Read | Authority |
|---|---|---|
| Product behavior, rules (RC-##, US-##) | `SPEC.md` (SDD v0.5) | Wins on product |
| Sequencing, scope guardrails, agent guardrails | `INTENT.md` §1.3, §4, §6.3 | Wins on process and guardrails |
| Stack, components, boundaries, invariants | `docs/ARCHITECTURE.md` | Summary; fixed if it disagrees with the two above |
| Domain, privacy and safety rules, non-goals | `docs/POLICY.md` | Summary; fixed if it disagrees with the two above |
| Phase direction | `docs/ROADMAP.md` | High level only |
| What to build now | The assigned GitHub Issue + [Project](https://github.com/users/EthanScottWalden/projects/1) | Task intent, acceptance criteria, order |

- Read the Issue first, then only the doc sections it cites or that its change touches.
- The prototype (`docs/issue-assets/prototype/`) is a visual reference, not an authority. SPEC wins.
- If sources conflict, or a task needs a rule that isn't written down: **stop and flag it** (L2 or L3, §7). Never pick an answer.

## 2. Picking up work

- **Eligible:** Project Status = **Ready** *and* Human Review = **Approved**, not blocked by an open Issue, not already In progress. Prefer the lowest Phase, then Sequence. Use the `next-issue` skill to list them. The lead moves unblocked Backlog Issues in the current phase to Ready (the skill lists them); Human Review stays the owner's gate.
- The Issue body is the spec: goal, acceptance criteria, tests expected, non-goals. Don't widen it.
- **Stale Issue template text:** the "Tests expected → Screens: a check on an Android Emulator device" line and the "Project fields" snapshot in Issue bodies predate later decisions. §4 and the live Project win over them. That isn't a conflict to flag.
- **`contract` label:** a shared definition other Issues depend on. Never change a contract inside a feature Issue. Stop and propose a contract-change Issue.
- **`human-task` label:** a person must do part of it (billing, real-world data, owner input). Agents may do the rest, and must ask (HUMAN ACTION REQUIRED, §8) for the human part.
- **Status flow:** Ready → In progress (claim it) → Agent review (PR open) → In dev (merged to dev) → In staging → Done. The human handles staging approval and Done.
- **Setup Issues (lead):** run the environment preflight (`DEVELOPMENT.md` §2 "Setup preflight") before starting the implementer, and send the human **one** HUMAN ACTION REQUIRED with commands you have verified.
- **If you edit an Issue's body or acceptance criteria**, set its Human Review back to **Pending**.
- **Pace GitHub API calls.** Prefer one bulk read over many small ones, and make writes one at a time, not in tight loops. The helper account (`ClaudePeggleMaster`) was suspended once after a burst of Issue edits. Never use or ask for the owner's main account. A hook enforces this: more than 6 GitHub writes a minute, or a write from a subagent (other than `push` of its own `feature/*`, `fix/*` or `docs/*` branch), is blocked. Raise the limit for one session with `GH_GUARD_MAX_WRITES_PER_MIN`.

## 3. Build / run / test

_Android (#11), Functions + emulator (#12) and CI (#54) are set up; full detail in `DEVELOPMENT.md` §2._

Agents run Gradle through `android/scripts/sandbox-gradlew.sh <tasks>` (sandbox proxy and temp dir); humans use `./gradlew`.

- Android build: `./gradlew assembleDebug` (repo root) (details: `DEVELOPMENT.md` §2)
- Functions unit tests (emulator): `cd functions && npm test` (agents install with `functions/scripts/sandbox-npm.sh ci`). End-to-end through the Functions emulator: `npm run test:e2e` (humans/CI only, blocked in the agent sandbox)
- Security Rules tests (emulator): same command (`cd functions && npm test`)
- Start the emulator: `cd functions && npm run emulators`
- **Owner emulator tests:** whenever you ask the owner to test on the emulators (device checks included), remind them first to pull the same branch in **both** the Windows clone and the WSL checkout `~/ColPool` (plus `npm ci` in `functions/`) and restart the emulators. The emulators run from WSL, so a stale WSL copy runs old Rules (`DEVELOPMENT.md` §2, owner request 2026-12-01).

## 4. Definition of Done

- The Issue's acceptance criteria are met.
- The Issue's "Tests expected" exist and pass:
  - Rules changes: emulator tests.
  - Functions: unit tests against the emulator.
  - Time-based logic: fixed data, including a daylight-saving week.
  - Screens: screenshot-test images of the screen attached to the PR; the human checks it on a device against the named prototype screen during the staging review (`DEVELOPMENT.md` §2).
- CI is green (the `ci-ok` check, `DEVELOPMENT.md` §2). No secrets or keys committed.
- User-facing text uses POLICY §11 terms and 12-hour Pacific times.
- Any decision the Issue was meant to settle is recorded (§6).

## 5. Branches and PRs

Branch model: `feature/*` → `dev` → `staging` → `main`.

- Branch from up-to-date `dev`: `feature/<issue#>-<slug>`, `fix/<issue#>-<slug>` or `docs/<slug>`. Create it with `git fetch origin` then `git checkout --no-track -b <branch> origin/dev` (with tracking, git writes the read-only `.git/config` and the switch stops halfway, 2026-12-08); never check out the local `dev` (the sandbox's read-only `.claude` files leave a half-switched tree; `DEVELOPMENT.md` §3).
- **All changes reach `dev` through a PR** made with the GitHub script (`node .claude/hooks/github.mjs pr-create --base dev ...`). Never push directly to `dev`. The PR body says `Closes #N`. Merge with `node .claude/hooks/github.mjs pr-merge <n>` as soon as CI passes and the work meets §4. Don't hold a `dev` PR because a `dev` → `staging` PR is open: merge it, update that PR's review map, and have it re-checked (owner, 2026-12-08).
- **When a task is complete and ready for human review**, open a PR from `dev` into `staging` (`node .claude/hooks/github.mjs pr-create --base staging --head dev ...`) with a short brief (§8). No checkboxes in PR descriptions (owner decision 2026-12-03).
- **Every `dev` → `staging` PR carries a review map** (owner decision 2026-12-07): the whole diff sorted into **Must read**, **Skim** and **Skip**, each entry with the path, the lines and why. Security Rules, auth, consent, private data, contracts, seat and request paths, CI and `.claude/` guardrails, and `SPEC.md`/`INTENT.md`/`POLICY.md`/`CLAUDE.md` changes are always Must read. An **independent verifier** (review-map lens) checks the map against the diff, and the PR goes up only after it passes. Format: `DEVELOPMENT.md` §2 "Staging review map".
- `staging` and `main` are human-only. The agent account can't push, approve or merge there, and must not try to work around that.
- After the human merges a promotion into `staging` or `main`, the lead opens a `docs/sync-promotions` PR that merges `staging` and `main` back into `dev`, so `dev` is never shown as behind for merge commits alone (owner decision 2026-11-17).
- After a `feature/*`, `fix/*` or `docs/*` PR merges into `dev`, the lead deletes its branch on GitHub (`node .claude/hooks/github.mjs branch-delete <branch>`, owner decision 2026-11-12).
- No force-pushes. Don't delete `dev`, `staging` or `main`.
- If a PR includes `prompt.md`, delete `prompt.md` in that PR's final commit.

## 6. Documentation

- **Recording a decision an Issue settles:** put the detail in the ADR or doc the Issue names (e.g. `docs/adr/0001-android-setup.md`, `docs/data-model.md`). Then add a one-line value plus a link in `docs/ARCHITECTURE.md` §2, and remove the item from §9.
- Don't change product rules in `docs/POLICY.md` without a recorded human decision.
- `SPEC.md` and `INTENT.md` change only with approval from both the lead and the human.
- **Weekly agentic retrospective:** docs-keeper updates the current week's `docs/agentic-retrospectives/YYYY-MM-DD.md` (weeks run Sunday to Saturday, named by the Sunday) on every docs pass and starts a new file each Sunday (format in that folder's `README.md`; owner decision 2026-11-16). Each file ends with **Presentation notes** for the owner's weekly course update, kept current as Issues merge (owner decision 2026-11-22).
- Keep this file short. Detailed procedures go in `DEVELOPMENT.md` or the docs above.

## 7. Escalation levels

Escalation depends on consequence, not branch. L2 and L3 apply inside `dev` too.

| Level | Behavior | ColPool examples |
|---|---|---|
| **L0** Routine | Resolve silently. | A test fails and then is fixed; lint or compiler fixes; a small refactor. |
| **L1** Noteworthy | Resolve it; mention it briefly in the summary. | A minor scope adjustment inside the Issue; a non-breaking dependency patch; tech debt found and handled. |
| **L2** Decision needed | Pause that decision path; ask (§8) with a recommendation; keep doing independent work. | An unclear product rule; a UX tradeoff; a new dependency outside the setup Issue's approved list, or a new cost (`DEVELOPMENT.md` §2); any architecture choice, including the ones ARCHITECTURE §2 says to "decide in the issue" (UI toolkit, min SDK, Firestore layout, RC-32 lookup); interpreting policy; a prototype vs SDD difference. |
| **L3** Stop the line | Don't do the risky action until explicitly resolved. | Changing Security Rules or the privacy/consent model beyond the Issue; changing a contract; deleting data or records; secrets or keys; Firestore region; billing; deploying to the real Firebase project (process not decided yet); anything in POLICY §13 non-goals; a contradiction with SPEC; irreversible git or GitHub actions. |

## 8. Talking to the human

- **Only ask when the answer is genuinely open** (owner decision 2026-12-07). If one option clearly beats the others, even where an Issue says "decide in this Issue", don't ask: take it, record it on the Issue, and mention it in the brief (L1). Ask (L2) only when there's a real reason the owner might not pick the recommendation, and offer only the real alternatives, however many that is. L3 actions still need explicit approval.
- **Questions:** use the structured choice UI. Put the recommended option first, marked "(Recommended)". Give each option a concrete practical effect. Never bury a question in a status update. If the UI isn't available, use this format:

  ```
  DECISION NEEDED: <short title>
  Why this matters: <1-3 sentences in product language>
  A. <recommended> (Recommended): Practical effect: … Tradeoff: …
  B. <alternative 1>: Practical effect: … Tradeoff: …
  C. <alternative 2>: ...
  Reply with A/B/..., or tell me a different direction.
  ```

- **Answers:** put the answer to a human question in the last message of the turn, after any tool calls (or answer first, then start tools). Text sent alongside a tool call can scroll past unseen, especially on Remote Control. When asked about one risk, list the related ones and which fix covers which (owner decision 2026-12-03, #32).
- **Phone notifications:** when Remote Control is connected, send a push notification (PushNotification) for every L2 and L3 escalation and when a HUMAN ACTION is ready, in addition to the in-session question (owner decision 2026-11-26).
- **Missing permission:** say it once, clearly, then keep doing independent work:

  ```
  HUMAN ACTION REQUIRED
  Action: <exact command, UI path or steps>
  Why I can't: <permission or credential missing>
  Why it's needed / Benefit: <…>
  Expected result: <what you should see>
  How I'll verify: <check I'll run before resuming>
  ```

- **Evidence:** in GitHub writes and briefs, cite only commits, commands and results you produced or read in this session. If you didn't check something, say so or leave it out.
- **End of a task:** a short brief covering outcome, user-visible effect, how it was verified, remaining risks, and "Decision needed: none" (or a separate DECISION NEEDED block).

## 9. Agents and skills

Project agents go in `.claude/agents/` and skills in `.claude/skills/`.

The main session runs as `lead` (`.claude/settings.json`). It is the only agent that talks to the human, spawns other agents, or writes to GitHub (PRs, merges, Issue and Project changes). Subagents may only `push` their own branches (see Guardrails).

| Agent | Use for | Edits |
|---|---|---|
| `product-domain` | Unclear Issue intent; RC/US rules, privacy, consent, wording; prototype vs SPEC | No |
| `architect` | Data model, contracts, new functions, transactions, dependencies, "decide in issue" choices | No |
| `implementer` | Writing code, tests and decision records once the plan is settled | Code, tests, docs the Issue names |
| `verifier` | UX, QA and security review of a change | No |
| `docs-keeper` | Doc consistency and drift | Docs (`SPEC.md`/`INTENT.md` only with lead + human approval) |

**Running agents** (owner decision 2026-11-24, after the 2026-11-23 parallel-implementer incident):
- **One editing agent at a time** (implementer or docs-keeper), in the main checkout, never in a git worktree. Read-only agents (architect, product-domain, verifier) may run alongside it. Approving which Issues may start doesn't change how many editing agents run; only the owner, for a stated session, can.
- **After any interruption**, the lead lists every background agent (running or stopped, and why), restarts any the owner didn't ask to stop, and says so in one line.

**Skills:**
- `next-issue` lists eligible Issues in rank order, limited to the current phase. It also lists unblocked Backlog Issues for the lead to move to Ready (owner decision 2026-11-17); it never changes Human Review.
- Doc-link skills, each with official links plus ColPool constraints: `firebase-auth-docs`, `cloud-functions-docs`, `firestore-docs`, `maps-routes-docs`, `maps-places-docs`, `kotlin-docs`. Use the matching one before relying on memory for an external API.
- Preloaded: all six in `implementer` and `architect`; Auth, Functions and Firestore in `verifier`.
**Guardrails** (`.claude/settings.json`):
- Deny rules for deploys, Firebase deletes, force-pushes and direct pushes to `dev`/`staging`/`main`.
- An allowlist for read-only `git` commands and for the GitHub script.
- **GitHub goes only through `node .claude/hooks/github.mjs <op>`** (run it with no op for the list). It is the only command outside the sandbox with the token, runs no shell, and allows only named operations (`DEVELOPMENT.md` §3). Raw `gh` and `git push` run sandboxed without the token, and the hook denies them.
- `.claude/hooks/agent-guard.mjs`: blocks starting an implementer or docs-keeper in a worktree.
- `.claude/hooks/gh-guard.mjs`: who may run which operation (writes lead-only; `push` also implementer `feature/*` and `fix/*`, docs-keeper `docs/*`); the script must be called exactly, on its own; write pacing; a Human Review reminder after Issue edits.

GitHub rulesets remain the real guard for `dev`/`staging`/`main`. PRs into `dev` need no owner approval, including changes to `SPEC.md`, `INTENT.md`, `CLAUDE.md`, `docs/POLICY.md`, `.claude/` and `.github/`; the owner reviews them in the `dev` → `staging` PR (owner decision 2026-11-16). §6 still applies: `SPEC.md` and `INTENT.md` change only with the human's approval.

**Sandbox:** run Claude Code in WSL2, where the sandbox in `.claude/settings.json` applies (see `DEVELOPMENT.md`). On native Windows there's no sandbox, and unsandboxed commands are off, so Claude Code there can't run commands. That's deliberate. Never work around a sandbox block; propose an allowlist change in a PR.
