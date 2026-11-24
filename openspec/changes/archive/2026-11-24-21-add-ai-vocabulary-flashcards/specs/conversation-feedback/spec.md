# Spec Delta

## ADDED Requirements

### Requirement: Add suggested vocabulary to flashcards
`POST /api/conversations/{id}/feedback/vocabulary/cards` with `items`, a non-empty list of positions in the feedback's `vocabulary` (0-based, at most the list's size), SHALL create one card per position in the conversation's student's flashcards:
- the card's front SHALL be the item's `term` and its back the item's `meaning`;
- the card's `source` SHALL be `AI`;
- the card text SHALL come only from the stored feedback.

Repeated positions SHALL count once. A position outside the list SHALL respond 400 with an entry for `items` in `errors`. Terms the student already has SHALL be skipped by the duplicate rule of student flashcards. The system SHALL respond 200 with `added` (the new cards) and `skipped` (the skipped terms), also when every term was skipped. The student's card limit SHALL apply (409).

Who may add:
- the `STUDENT` who owns the conversation;
- the student's `TEACHER` when the conversation is shared;
- anyone else who cannot read the conversation SHALL receive 404, and admins SHALL receive 403.

A conversation without feedback SHALL respond 409.

#### Scenario: Student adds two suggestions
- **WHEN** the student posts `items: [0, 2]` for their conversation whose feedback suggests "sightseeing", "trip" and "favorite"
- **THEN** the system responds 200 with cards "sightseeing" and "favorite" whose backs are their meanings and whose `source` is `AI`

#### Scenario: Already in the flashcards
- **WHEN** the student already has a card "Trip" and posts the position of "trip"
- **THEN** the system responds 200 with nothing added and "trip" in `skipped`

#### Scenario: Teacher adds on a shared conversation
- **WHEN** the student's teacher posts `items: [1]` for a shared conversation with feedback
- **THEN** the card is added to that student's flashcards with `source: AI`

#### Scenario: Unshared conversation for the teacher
- **WHEN** the teacher posts for a conversation that is not shared
- **THEN** the system responds 404

#### Scenario: Position out of range
- **WHEN** the student posts `items: [7]` for a feedback with 3 suggestions
- **THEN** the system responds 400 with an error for `items`

#### Scenario: No feedback yet
- **WHEN** the student posts for an ended conversation without feedback
- **THEN** the system responds 409

#### Scenario: Admin
- **WHEN** an admin posts for a shared conversation
- **THEN** the system responds 403

### Requirement: Suggestions already in the flashcards
Each `vocabulary` item of a feedback SHALL carry `inFlashcards`: true when the conversation's student has a card whose front matches the item's `term` by the duplicate rule of student flashcards. It SHALL reflect the student's cards at the time of reading.

#### Scenario: After adding
- **WHEN** the student adds "sightseeing" and reads the conversation again
- **THEN** that vocabulary item has `inFlashcards: true` and the others `false`
