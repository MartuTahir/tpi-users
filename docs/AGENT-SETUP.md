# Agent setup

Everyone on the team uses a coding agent, and not the same one. This page gets
all of them to the same starting point.

Two things need to be in place before you write a line of code:

1. **The house rules** — what this subsystem does not negotiate, and why.
2. **The commands** — bringing the stack up, running the regression suite,
   pulling a verification code out of the database.

The rules are the part that matters. The commands are convenience.

---

## What you get

| Piece | What it is | Works with |
|---|---|---|
| `AGENTS.md` | The house rules, at the root of each repository | every agent listed below |
| `CLAUDE.md` | Points Claude Code to the shared house rules | Claude Code |
| `COMMANDS.md` | Repository build and quality commands | any agent |
| `scripts/regresion.sh` | 64 end-to-end checks against the running system | any shell |

If your agent reads `AGENTS.md`, it has the rules it needs. Repository commands
remain available in `COMMANDS.md` and `scripts/` without agent-specific setup.

---

## Claude Code

Start Claude Code from the repository root. `CLAUDE.md` points it to
`AGENTS.md`; this repository does not include a local plugin marketplace or
custom slash commands.

---

## Cursor

Cursor reads `AGENTS.md` from the repository root automatically — that is the
house rules covered, with no setup.

Use `COMMANDS.md` and the scripts already present under `scripts/` for repository
commands.

---

## opencode

Reads `AGENTS.md` from the repository root. Same as Cursor: the rules come for
free.

Use `COMMANDS.md` and the scripts already present under `scripts/` for repository
commands.

---

## Antigravity

Reads `AGENTS.md` from the repository root.

Use `COMMANDS.md` and the scripts already present under `scripts/` for repository
commands.

---

## Any other agent

`AGENTS.md` at the repository root is the portable format and covers the rules.
`COMMANDS.md` documents the available repository commands.

---

## Check that it worked

Ask your agent:

> ¿Por qué users-service no publica puertos en el compose?

If the answer explains that the microservice trusts the `X-*` headers **because
nobody can reach it without going through the gateway**, and that publishing the
port would let anyone act as an administrator with a single header, the rules are
loaded. If the answer is vague, the file is not being read — check that
`AGENTS.md` is at the repository root and start a fresh session.

---

## Your loop vs. the integration step

**Your loop is `mvn -q clean verify` inside your repository.** The integration tests
use Testcontainers: they start their own MySQL, Redis and Kafka and need nothing
else. No compose, no other service, no coordination. That is the loop you should
be running dozens of times a day, and it is the one your task's acceptance check
refers to.

**The full stack is the integration step.** The subsystem's
`docker-compose.yml` is orchestrated outside these repositories (`DEC-40`) and
brings up the gateway, both services, MySQL, Redis, Kafka and Eureka together.
That is what `scripts/regresion.sh` talks to, over port 8080.

If you do not have that workspace, **do not write a compose to get around it.**
The real one carries security rules an improvised one will not — starting with
the fact that no microservice publishes a port. Ask for the workspace instead.

| You want to... | You need |
|---|---|
| Run your task's tests | `mvn -q clean verify` in your repo — **nothing else** |
| Run the service itself, locally | RS256 keys: `bash scripts/gen-dev-keys.sh` (needs `openssl`; on Windows run it from Git Bash) |
| Check you did not break the contract | the integration workspace + `scripts/regresion.sh` |
| Read a verification code or an activation link | the stack up, then inspect the queued `outbox_events` record |

---

## While you work

**Before your first commit of the day**, bring the stack up and run the
regression suite. Sixty-four checks, about three minutes. A red result on
something you have not touched means someone else's merge broke it, and that is
much cheaper to find in the morning than at the end of the sprint.

**Never publish a microservice port to debug.** `users-service` does not
validate the JWT: it trusts the `X-*` headers precisely because the gateway is
the only way in. With the port published, this works — no password, no token, no
second factor:

```bash
curl -X DELETE http://localhost:8082/api/users/{id} -H "X-User-Roles: ADMIN"
```

Use `docker compose logs` and `docker compose exec` instead.

**There is no mail server.** Verification codes and activation links are queued
in the `outbox_events` table.
