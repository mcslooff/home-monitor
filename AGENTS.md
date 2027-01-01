# Working agreements

- Start each issue on a new feature branch in the existing checkout. Do not
  create a worktree by default; use one only when necessary and remove it after
  completion.
- A PR must close the issue it implements (for example, `Closes #120`).
- Ask the owner about missing source semantics or consequential decisions before
  implementation. Record confirmed answers and continue; do not silently pause
  work at a merely documented blocker.
- After successful CI and merge, remove the local feature branch and any
  temporary worktree. Leave remote feature-branch cleanup to the owner.
- Prefer Lombok for generated boilerplate such as constructor injection and
  getters. Keep immutable value models as Java records; use `@Builder` when named
  fields improve readability. Keep constructors with invariant checks explicit.
- Prefix every JUnit test method name with `test`; lifecycle methods and helpers
  are exempt. Checkstyle enforces this naming rule.
- Do not add attack-style code, including in tests or diagnostic scripts. The owner
  explicitly excludes network tests that attempt cross-device publishing,
  wildcard subscriptions, unauthorized retained-message writes, or broker bypasses.
- Use permitted-operation integration tests and policy-only unit tests instead.
  Document verification gaps rather than adding excluded tests.
- Keep Moquette unchanged unless the owner explicitly approves otherwise. Its
  documented limitations are accepted for this private, trusted-network deployment;
  do not claim complete topic isolation or suitability for public exposure.
