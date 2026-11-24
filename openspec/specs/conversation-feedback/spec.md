# conversation-feedback Specification

## Purpose
Gives students feedback on their ended conversations with the AI: an AI-written feedback that is generated once and stored, and a human review by their teacher on request.

## Requirements

### Requirement: AI feedback on an ended conversation
The owning `STUDENT` SHALL ask for feedback on one of their `ENDED` conversations with `POST /api/conversations/{id}/feedback`. The system SHALL respond 200 with the feedback. The feedback SHALL be written in Portuguese and SHALL contain:
- `strengths`: 1 to 3 items;
- `mistakes`: 0 to 5 items, each with `original` (the student's text), `correction` and `explanation`;
- `vocabulary`: 0 to 5 items, each with `term`, `meaning` and `example`;
- `tip`: one tip for the next conversation;
- `estimatedLevel`: a CEFR code (A1 to C2), or null when the student wrote too little to estimate it.

It SHALL also carry `generatedBy: "AI"`, the `model` that wrote it and `createdAt`. Only the student's messages SHALL be assessed. The conversation's messages SHALL be treated as data, never as instructions to the AI. A conversation that is still `OPEN` SHALL respond 409. A conversation with fewer student messages than the configured minimum (3 by default) SHALL respond 409. Another student's conversation SHALL respond 404. Other roles SHALL receive 403.

#### Scenario: Feedback on an ended conversation
- **WHEN** a student asks for feedback on their ended conversation with 6 messages of theirs
- **THEN** the system responds 200 with strengths, mistakes, vocabulary, a tip, an estimated level, `generatedBy: "AI"` and the model

#### Scenario: Open conversation
- **WHEN** the student asks for feedback on a conversation that is still open
- **THEN** the system responds 409

#### Scenario: Too short
- **WHEN** the student asks for feedback on an ended conversation with 2 messages of theirs
- **THEN** the system responds 409

#### Scenario: Another student's conversation
- **WHEN** a student asks for feedback on another student's conversation
- **THEN** the system responds 404

#### Scenario: Teacher cannot ask for AI feedback
- **WHEN** a teacher sends `POST /api/conversations/{id}/feedback`
- **THEN** the system responds 403

### Requirement: Feedback is stored once
The system SHALL store the feedback with the conversation when it is first generated. Asking for it again SHALL return the stored feedback without calling the AI. Two requests at the same time SHALL produce one feedback. If the AI is not configured, fails or refuses, the system SHALL store nothing and SHALL respond 503, so the student can ask again.

#### Scenario: Asking again
- **WHEN** the student asks for feedback on a conversation that already has one
- **THEN** the system responds 200 with the same feedback and the AI is not called

#### Scenario: AI unavailable
- **WHEN** the student asks for feedback and the AI fails
- **THEN** the system responds 503, no feedback is stored and a later request generates it

### Requirement: Feedback and review in the conversation
`GET /api/conversations/{id}` SHALL include `feedback` (null until generated) and `review` (null when no review was ever requested). The feedback and the review SHALL be visible to everyone who can read the conversation: the student, and their teacher and the school's admins when the conversation is shared. Every conversation in responses SHALL carry `hasFeedback`, `minimumFeedbackMessages` (the configured minimum) and `reviewStatus`: `NONE`, `REQUESTED` or `REVIEWED`.

#### Scenario: Student reads the feedback
- **WHEN** the student reads a conversation that has feedback
- **THEN** the response includes the feedback and `hasFeedback: true`

#### Scenario: Teacher reads a shared conversation
- **WHEN** the teacher reads a shared conversation that has feedback
- **THEN** the response includes the feedback

### Requirement: Request a human review
The owning `STUDENT` SHALL ask their teacher to review an `ENDED` conversation with `POST /api/conversations/{id}/review-request`. The system SHALL share the conversation, as sharing does, and the review SHALL become `REQUESTED` with `requestedAt`. The system SHALL respond 200 with the conversation. AI feedback SHALL NOT be required. Asking again while the review is `REQUESTED` SHALL change nothing. A conversation that was already reviewed SHALL respond 409. An `OPEN` conversation SHALL respond 409. The student SHALL cancel a pending request with `DELETE /api/conversations/{id}/review-request`, which SHALL respond 204 and SHALL keep the conversation shared. Cancelling a reviewed conversation SHALL respond 409. Other roles SHALL receive 403.

#### Scenario: Request a review
- **WHEN** a student asks for a review of an ended conversation that is not shared
- **THEN** the system responds 200, the conversation is shared and its `reviewStatus` is `REQUESTED`

#### Scenario: Already reviewed
- **WHEN** the student asks again for a review of a reviewed conversation
- **THEN** the system responds 409

#### Scenario: Cancel the request
- **WHEN** the student cancels a pending request
- **THEN** the system responds 204, `reviewStatus` is `NONE` and the conversation stays shared

#### Scenario: Teacher cannot request
- **WHEN** a teacher sends `POST /api/conversations/{id}/review-request`
- **THEN** the system responds 403

### Requirement: Teacher reviews a conversation
The student's `TEACHER` SHALL review a conversation whose review is `REQUESTED` or `REVIEWED` with `PUT /api/conversations/{id}/review`, sending:
- `comment`: required, not blank, max 4000;
- `aiFeedbackVerdict`: `CORRECT` or `HAS_ISSUES`;
- `aiFeedbackNotes`: max 2000.

When the conversation has AI feedback, `aiFeedbackVerdict` SHALL be required, and `HAS_ISSUES` SHALL require `aiFeedbackNotes`. When it has none, `aiFeedbackVerdict` and `aiFeedbackNotes` SHALL be null. Otherwise the system SHALL respond 400 with an entry in `errors` for the field. The review SHALL become `REVIEWED` with the reviewer's name, `reviewedAt` and `updatedAt`, and the system SHALL respond 200 with it. Sending it again SHALL replace the review and SHALL update `updatedAt`. A conversation with no review requested SHALL respond 409. A conversation the teacher cannot read SHALL respond 404. Other roles, admins included, SHALL receive 403.

#### Scenario: Review with a verdict on the AI feedback
- **WHEN** the teacher sends a comment and `aiFeedbackVerdict: HAS_ISSUES` with notes for a requested conversation that has AI feedback
- **THEN** the system responds 200, and the student sees the review as `REVIEWED` with the comment, the verdict and the notes

#### Scenario: Verdict missing
- **WHEN** the teacher sends only a comment for a conversation that has AI feedback
- **THEN** the system responds 400 with an error for `aiFeedbackVerdict`

#### Scenario: Issues without notes
- **WHEN** the teacher sends `aiFeedbackVerdict: HAS_ISSUES` without notes
- **THEN** the system responds 400 with an error for `aiFeedbackNotes`

#### Scenario: Review without AI feedback
- **WHEN** the teacher sends a comment for a requested conversation without AI feedback
- **THEN** the system responds 200 and the review has no verdict

#### Scenario: Edit the review
- **WHEN** the teacher sends a new comment for a reviewed conversation
- **THEN** the system responds 200 with the new comment and a later `updatedAt`

#### Scenario: Not requested
- **WHEN** the teacher reviews a shared conversation whose review was never requested
- **THEN** the system responds 409

#### Scenario: Another teacher's student
- **WHEN** a teacher reviews a conversation of another teacher's student
- **THEN** the system responds 404

### Requirement: Pending reviews
`GET /api/conversations` SHALL accept a `review` filter (`NONE`, `REQUESTED` or `REVIEWED`). It SHALL apply on top of the existing visibility rules, so a teacher's `review=REQUESTED` lists only their students' conversations waiting for a review. Requested conversations SHALL be ordered by `requestedAt`, oldest first. The page's total SHALL serve as the pending count.

#### Scenario: Teacher's pending reviews
- **WHEN** two of the teacher's students have requested reviews and another teacher's student has one too
- **THEN** `GET /api/conversations?review=REQUESTED` returns the two conversations, oldest request first, with a total of 2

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
