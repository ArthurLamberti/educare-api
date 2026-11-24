# Design

## Context
- **Cards today:** cards (`flashcard.Card`) belong to one student and are created only by the teacher, through
  `FlashcardService.addNew`. That method locks the student row, applies the duplicate rule (`Card.keyOf` on the
  front, unique `(student_id, front_key)`) and the 2000-card limit. It also checks that the current user is the
  student's teacher.
- **Feedback from change 20:** the feedback is stored as JSON in `conversation_feedback.content`, with
  `vocabulary` items `{term, meaning, example}`. Only the conversation's owner, and the teacher and admins on a
  shared conversation, can read it.

## Goals / Non-Goals

**Goals:**
- One click per word, or for all of them, with no retyping and the same duplicate rule as every other card.
- The AI origin of a card is known forever and visible wherever the card is shown.
- Students gain no general power over cards.

**Non-Goals:**
- Letting students create, edit or delete their own cards.
- Changing the AI's suggestions before adding them. The teacher can edit the card afterwards, and the card stays
  marked `AI`.
- Linking a card back to its conversation.
- Adding the example to the card. The user chose term on the front and meaning on the back.

## Decisions

### Positions, not text
- **The request** sends positions in the stored vocabulary list. The service builds the cards from the stored
  feedback, so the `AI` source always means "text written by the AI".
- **Alternative considered:** sending the terms themselves. It would let a client label any text as AI, and it
  would need matching anyway.

### Source as a column fixed at creation
- **V25:**
  ```sql
  ALTER TABLE cards ADD COLUMN source VARCHAR(10) NOT NULL DEFAULT 'TEACHER'
      CONSTRAINT ck_cards_source CHECK (source IN ('TEACHER','AI'));
  ```
- **The entity:** `Card` gets `source: CardSource` as a constructor parameter with `updatable = false`. `edit()`
  does not touch it.
- **Responses:** `CardResponse` and `QueueCard` add `source`.

### Reusing the batch logic
- **The core:** `FlashcardService.addNew` is split.
  - The public method keeps the teacher check and passes `source = TEACHER`.
  - A new internal `addFor(student: Student, requests, source)` holds the existing logic: lock, duplicates,
    limit and save.
- **The conversation service** calls `addFor` with the conversation's student. It has already checked who may
  add:
  - the student owns the conversation, or the teacher can see it under the change 20 rules;
  - an admin gets 403 from `@PreAuthorize("hasAnyRole('STUDENT','TEACHER')")`.
- **All skipped:** `addFor` does not throw, unlike `addAll`. The new endpoint answers 200, because the web shows
  "already in your flashcards" rather than an error.

### `inFlashcards` at read time
- When a feedback is returned, a single query fetches the student's cards whose `front_key` is in the keys of the
  feedback's terms (`findByStudentIdAndFrontKeyIn`, already there). Each item is then marked.
- It is computed, not stored, so a card deleted by the teacher shows the word as addable again.

## Risks / Trade-offs
- **A wrong meaning becomes a card.** The card is marked `AI` everywhere, and the teacher can fix or delete it.
  The feedback's review (change 20) can point it out.
- **Teacher and student add the same word at the same time.** The student row lock and the unique index
  already cover it: one of them gets the word in `skipped`.

## Migration Plan
V25 gives every existing card `TEACHER`. Rollback: drop the column.

## Open Questions
None. The user chose:
- the student and the teacher can both add;
- the term goes on the front and only the meaning on the back;
- words are added one by one or all at once.
