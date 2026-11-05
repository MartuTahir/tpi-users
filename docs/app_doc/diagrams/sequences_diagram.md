# Sequences Diagrams

## Login with a second factor

A wrong password and an unknown account answer the same way, on purpose. The
session is carried by the `fu_at` / `fu_rt` cookies, never in the response body.

```plantuml
@startuml
[[!include ./diagrams/sequences.puml]]
@enduml
```

## Outbox: how an event reaches Kafka

Events are written to `outbox_events` in the same transaction as the data
change and sent by a poller. See `docs/runbooks/outbox-parked-events.md` for
what to do with events that exhaust their retries.

```plantuml
@startuml
[[!include ./diagrams/outbox.puml]]
@enduml
```

## Async student enrollment

The roster is queried at email activation. A student who is not on the roster,
or when Courses is unavailable, waits in `PENDING_COURSE` until Courses
publishes `STUDENT_ENROLLED` or the reconciler finds them on the roster.

```plantuml
@startuml
actor Student
actor Professor
participant "Gateway / Users" as Users
database Redis
participant Courses
queue "Kafka\nusers.events" as UE
queue "Kafka\ncourses.events" as CE

== Registration ==
Student -> Users: POST /registration/student (invitationCode, legajo)
Users -> Redis: save invitacion:{email} (TTL 7d, configurable)
Users --> Student: 201, activation mail sent

== Email activation and roster check ==
Student -> Users: activate email (token)
Users -> Courses: GET roster-membership (invitationCode, email)
alt 200 MEMBER
    Courses --> Users: member
    Users -> Users: ACTIVE
else 404 NOT_MEMBER or unavailable (timeout, 5xx, 401/403)
    Courses --> Users: 404 / error
    Users -> Users: PENDING_COURSE (cause logged, same mail and response)
end
Users -> UE: STUDENT_REGISTERED (user_id, student_number, invitation_code, institutional_email)\nvia outbox

== Enrollment in Courses ==
UE -> Courses: STUDENT_REGISTERED
alt roster match or valid invitation code
    Courses -> Courses: enrollment VALIDATED
    Courses -> CE: STUDENT_ENROLLED (ROSTER_MATCH / INVITATION_CODE)
else not validated
    Courses -> Courses: enrollment PENDING
    Professor -> Courses: reviews pending list and approves
    Courses -> Courses: enrollment VALIDATED
    Courses -> CE: STUDENT_ENROLLED (MANUAL_TEACHER)
end

== Account activation ==
CE -> Users: STUDENT_ENROLLED
Users -> Users: PENDING_COURSE -> ACTIVE (a new event_id for the same user changes nothing)
Users -> Student: WHITELISTING_RESOLVED mail (once)

== Periodic reconciler (every 5 min, max 12 attempts) ==
loop each STUDENT in PENDING_COURSE
    Users -> Redis: read invitacion:{email}
    alt code missing or attempts exhausted
        Users -> Users: skip
    else
        Users -> Courses: GET roster-membership
        alt MEMBER
            Users -> Users: PENDING_COURSE -> ACTIVE
            Users -> Student: WHITELISTING_RESOLVED mail
        else NOT_MEMBER / unavailable
            Users -> Redis: count attempt
        end
    end
end
@enduml
```
