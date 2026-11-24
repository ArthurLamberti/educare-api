# Spec Delta

## ADDED Requirements

### Requirement: Card source
Every card SHALL have a `source`: `TEACHER` for cards created by a teacher through the card endpoints, or `AI` for cards created from an AI vocabulary suggestion. The source SHALL be set at creation and SHALL NOT change, also when the teacher edits the card. Cards that existed before this requirement SHALL have `source: TEACHER`. Every card in responses (`GET /api/cards`, `GET /api/students/{id}/cards`, created and edited cards) and every card of the study queue SHALL carry `source`.

#### Scenario: Teacher's card
- **WHEN** a teacher adds a card
- **THEN** the card has `source: TEACHER`

#### Scenario: Editing keeps the AI source
- **WHEN** a teacher edits the back of a card with `source: AI`
- **THEN** the card keeps `source: AI`

#### Scenario: Study queue
- **WHEN** a student's queue holds a card added from an AI suggestion
- **THEN** that card has `source: AI` in the queue
