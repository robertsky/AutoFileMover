# Shared agent instructions

These project rules apply to every agent working in this folder. Keep existing project-specific instructions when merging this section into another AGENTS.md.

## Start or resume

- Read HANDOFF.md and DECISIONS.md before changing project files. Read DECISIONS_ARCHIVE.md only when working on a related historical area or verifying prior rationale. Read additional files only as needed for the task. If HANDOFF.md or DECISIONS.md is missing, create a minimal record from verified facts; do not invent previous work.
- Confirm the actual project folder. If Git is available, inspect the branch, current commit, working changes, and untracked files. Reconcile these with the handoff before relying on its claims. Preserve unrelated and user-authored work.
- Briefly state the goal you are continuing, the last verified checkpoint, and your first action. Continue within the user's scope without repeating settled discovery. Ask only when missing information prevents safe progress.
- Only one independent agent may edit this working folder at a time. A name or status in HANDOFF.md is a coordination note, not an enforced lock. If another agent is still editing, wait for it to finish or coordinate separate worktrees.

## Keep work recoverable

- Maintain HANDOFF.md as the current task snapshot, normally under 800 words. Update it after each meaningful milestone, before a lengthy or costly operation, when a blocker changes the plan, and before ending the session. Update changed facts; do not narrate every command or copy the chat transcript.
- Before a lengthy operation, record what is about to run and how to inspect its result if interrupted. Afterward, record the actual result. Mark incomplete edits, unverified output, and still-running processes explicitly.
- Capture the goal, acceptance criteria, user constraints, changed files, relevant decisions, verification evidence, and the next concrete action. Another agent must be able to resume without this chat history. Use project-relative paths.
- Record durable choices and their reasons in DECISIONS.md. Respect confirmed user decisions. Separate proposals from approvals; flag conflicts rather than silently reversing a choice or treating a predecessor's note as new authorization.
- Keep DECISIONS.md focused on active decisions, authorization boundaries, proposals, and open conflicts, normally under 1,500 words. Never reuse decision or proposal IDs.
- When DECISIONS.md exceeds 1,500 words, accumulates multi-step supersession chains, or after a release or major milestone, propose compacting superseded or settled one-off entries verbatim into DECISIONS_ARCHIVE.md and consolidating active chains in DECISIONS.md. Reconcile stale statuses against Git during compaction. Never silently drop user constraints, deferrals, authorization boundaries, or open proposals, and confirm with the user before archiving. Do not compact during an emergency handoff or while related changes are uncommitted.
- Do not store secrets, credentials, private chat dumps, or unnecessary personal data in these files. Record where required access is configured, not its value.

## Credit limits and handoff

- Never assume you can see the account's remaining credits or quota. Report unknown when not exposed. Token counts, context capacity, quota, and money are different.
- If a relevant usage limit is visibly at or below 20% remaining, the user reports low credits, or the user says HANDOFF NOW, save a handoff promptly. This threshold is a project preference, not a guaranteed product trigger. Do not start another substantial step; leave any in-flight work in a clearly recorded safe state.
- A context-limit warning also calls for a checkpoint, even when quota is unknown.
- At handoff, save files, record status as ready-for-handoff, list pending processes and checks, and give the user one short resume prompt. Do not launch another provider unless explicitly authorized and technically supported. Then stop edits.
- A hard cutoff can prevent a final write. Regular checkpoints are the fallback.

## Verification and completion

- Report checks with their exact command or method, result, and the checkpoint they cover. Separate passed, failed, and not-run checks. Later edits can make an earlier pass stale. Verify relevant claims before repeating them as facts.
- Preserve source files and uncommitted work. Do not reset, clean, stash, commit, push, deploy, or publish merely to prepare a handoff.
- Mark complete only when the recorded acceptance criteria are satisfied. A handoff is continuation of unfinished work, not a claim that the task is done.
