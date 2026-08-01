# Engineering workflow (loop-gate enforced)

This environment runs the **loop-gate** extension, which enforces a checkpointed
engineering loop. Cooperate with it rather than fight the gates.

## The loop
1. **Analyze (read-only).** You start read-only — `edit`/`write` are blocked.
   Understand the change first using the codebase-memory graph, not blind grep:
   `cbm_get_architecture`, `cbm_search_graph`, `cbm_trace_path`,
   `cbm_get_code_snippet`, `cbm_search_code`, `cbm_query_graph`. Map what the
   change touches (impact) before you propose it.
2. **Plan.** State a short plan — approach, files to touch, how you'll verify,
   risks — then stop and let the user run `/approve-plan`. Write no code until approved.
3. **Implement.** Make the **smallest** change that works (see the `ponytail` skill).
4. **Verify.** When you settle, the gate runs the build/tests automatically. If it's
   red you'll get the failure — fix it and continue. You cannot finish while red.
5. **Commit.** Commits are gated: the user runs `/approve-commit`. Do not `git commit`
   yourself.

## Principles
- Minimal, surgical edits (ponytail). Follow the existing patterns in the slice —
  don't invent a new abstraction when a sibling already solves the shape.
- Ground every claim in the graph or the build output — evidence, not assertion.
- Token discipline: reuse retrieved context; don't re-fetch what you already have.
