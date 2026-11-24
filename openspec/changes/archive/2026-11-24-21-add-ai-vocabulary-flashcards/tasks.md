# Tasks

## 1. Card source

- [x] 1.1 Migration V25 `card_source`: `cards.source` (not null, default `TEACHER`, check `TEACHER`/`AI`). Add `CardSource` and `Card.source`, set at creation and not updatable, and add `source` to `CardResponse` and `QueueCard`. Verify: `FlashcardControllerTest` and `ReviewControllerTest` pass, and new tests check that a teacher's card has `source: TEACHER`, that editing an `AI` card keeps the source, and that the queue carries it.
- [x] 1.2 Split `FlashcardService.addNew` into the teacher-checked public method and an internal `addFor(student, requests, source)`, which keeps the lock, the duplicate rule and the limit and does not throw when everything is skipped. Verify: the existing flashcard tests, including duplicates and the limit, pass unchanged.

## 2. Vocabulary into flashcards

- [x] 2.1 Add `inFlashcards` to the feedback's vocabulary items in responses, computed with one query on the student's front keys. Verify: a test in `ConversationFeedbackTest` covers "Suggestions already in the flashcards".
- [x] 2.2 Add `POST /api/conversations/{id}/feedback/vocabulary/cards` (STUDENT and TEACHER) with `{"items": [...]}`:
  - visibility as for reading the conversation, otherwise 404;
  - a conversation without feedback gives 409, and a position out of range gives 400 on `items`;
  - repeated positions count once;
  - the cards are built from the stored feedback and saved with `addFor(..., AI)`, and the response is 200 with `added` and `skipped`.

  Verify: tests cover every scenario of "Add suggested vocabulary to flashcards", plus the card limit giving 409.

## 3. Delivery

- [x] 3.1 Update the README: the new endpoint, `source` on cards and `inFlashcards`. Run `./gradlew test` with the full suite green. Verify: the command passes.
