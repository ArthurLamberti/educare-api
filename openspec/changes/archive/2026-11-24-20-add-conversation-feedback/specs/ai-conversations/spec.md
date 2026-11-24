# Spec Delta

## MODIFIED Requirements

### Requirement: Share with the teacher
The owning student SHALL share an `ENDED` conversation with their teacher with `PUT /api/conversations/{id}/share` and stop sharing it with `DELETE /api/conversations/{id}/share`. Both SHALL respond 204 and SHALL do nothing if the conversation is already in that state. Sharing SHALL set `sharedAt`. Sharing an `OPEN` conversation SHALL respond 409. Once a conversation is unshared, the teacher and the admins SHALL no longer see it. Unsharing SHALL also cancel a pending review request. A review the teacher has already written SHALL be kept, and SHALL be visible again if the conversation is shared again. A shared conversation SHALL be visible to whoever is the student's teacher at the time of reading.

#### Scenario: Share
- **WHEN** the student shares an ended conversation
- **THEN** the system responds 204 and their teacher can read it

#### Scenario: Unshare
- **WHEN** the student stops sharing it
- **THEN** the system responds 204 and the teacher receives 404 for it

#### Scenario: Unshare cancels a pending review
- **WHEN** the student stops sharing a conversation whose review is `REQUESTED`
- **THEN** the system responds 204, its `reviewStatus` is `NONE` and it is not in the teacher's pending reviews

#### Scenario: Unshare keeps a written review
- **WHEN** the student stops sharing a reviewed conversation and shares it again
- **THEN** the conversation's `reviewStatus` is still `REVIEWED` with the teacher's comment

#### Scenario: Open conversation
- **WHEN** the student shares a conversation that is still open
- **THEN** the system responds 409

#### Scenario: Teacher cannot share
- **WHEN** a teacher sends `PUT /api/conversations/{id}/share`
- **THEN** the system responds 403
