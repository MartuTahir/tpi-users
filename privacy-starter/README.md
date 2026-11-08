# TPI Privacy Starter

Wire contract and helpers for the data-subject rights (ARCO, Law 25.326) events on `privacy.events`.
Version 0.1.0 holds what exists in tpi-users today: the envelope, the event names, the request and task
payloads, and the `Dissociator`, `Anonymizer` and `LegajoHasher` helpers. The handler, engine, outbound,
catalog, template, activity and sweep modules of the plan arrive with the orchestrator (PR 3).

## One jar for Boot 3 and Boot 4

It has no Spring dependency, only `jackson-annotations` (shared by Jackson 2 and 3, `provided`). The
contract test serializes and reads every fixture with **both** Jackson majors, so a single artifact serves
both families of consumers and no `-boot3` variant is needed (unlike authz-starter, which needs servlet and
Jackson-specific code).

## The contract is the fixtures

`src/test/resources/fixtures/*.json` are the contract; `WireContractTest` pins them. A service can honour
the contract without this library. Names are snake_case, `event_version` is 1, `organization_id` is also a
header, and events never carry a name, e-mail or student number.

## Package and consume

```sh
./privacy-starter/scripts/package-vendor-repo.sh   # from a clean, committed tree
```

It writes the Maven jar, pom and `SHA256SUMS` to `privacy-starter/target/tpi-libs/`. Copy them into the
consumer's `.mvn/tpi-libs/` and declare that directory as a `file://` repository, exactly as for
authz-starter. A published version is never rebuilt; fixes ship as a new patch version.
tpi-users consumes it from its own `.mvn/tpi-libs/`.
