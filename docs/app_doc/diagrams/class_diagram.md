# Class Diagram

## Domain model

The main entities, grouped by the module that owns them. Relations are by
`userId` / `organizationId` columns, not JPA associations, so the arrows show
ownership rather than mapped fields. Audit tables (`*_audit`) and the smaller
organization settings entities are left out; the full list lives in
`users/entities/` and `auth/entities/`.

```plantuml
@startuml
[[!include ./diagrams/class.puml]]
@enduml
```
