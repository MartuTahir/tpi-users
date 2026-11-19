# Components Diagrams

## Service and its neighbours

`auth` and `users` are modules of the same service and call each other through
three interfaces only (`CredentialService`, `EphemeralTokenService`,
`InvitationRedemptionService`); `ArchitectureTest` fails if anything crosses
the boundary another way. Kafka is a shared boundary: topics and payloads are a
contract with the owning teams, see `docs/KAFKA-EVENT-CONTRACTS.md`.

```plantuml
@startuml
[[!include ./diagrams/components.puml]]
@enduml
```
