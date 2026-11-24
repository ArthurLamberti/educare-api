# Proposal: AI-suggested vocabulary into the student's flashcards

## Why
The AI feedback of change 20 suggests up to 5 words or expressions per conversation. Students would only review
them if someone typed them into their flashcards. Adding them in one click closes the loop between
conversation practice and spaced repetition. The cards must stay marked as AI-made, because their meanings come
from the AI and can be wrong.

## What Changes
- **Add suggested words to the student's flashcards.**
  - `POST /api/conversations/{id}/feedback/vocabulary/cards` with `{"items": [0, 2]}`, the positions in the
    feedback's vocabulary list, creates cards with the term on the front and the meaning on the back.
  - The cards are built from the stored feedback only, so a client cannot create an "AI" card with its own
    text.
  - The student who owns the conversation can do it, and so can the student's teacher on a shared conversation.
    Admins get 403.
  - Words the student already has are skipped, using the same duplicate rule as other cards. The response lists
    `added` and `skipped` and is 200 even when everything was skipped.
- **AI origin on cards.**
  - Every card carries `source`: `TEACHER` (every existing card and those created through the current endpoints)
    or `AI`.
  - The source is set when the card is created and never changes, editing included.
  - It appears in card lists and in the study queue.
- **Which suggestions are already cards.** Each vocabulary item of a feedback carries `inFlashcards`: whether
  the student has a card with that front, under the same duplicate rule. The web can then show "already in your
  flashcards" without another call.
- **Students still cannot create free cards.** Only the AI's suggestions can be added by the student; writing,
  editing and deleting cards stay with the teacher.

## Capabilities

### New Capabilities
None.

### Modified Capabilities
- `conversation-feedback` (from change 20): adding the suggested vocabulary to flashcards, and `inFlashcards` on
  vocabulary items.
- `student-flashcards`: cards carry a `source` that is never changed.

## Impact
- **Database:** migration V25 adds `cards.source` (not null, default `TEACHER`, check `TEACHER`/`AI`).
- **Code:**
  - `flashcard`: `Card.source`, `CardResponse.source`, `QueueCard.source`, and one internal method to add cards
    with a source for a given student. It keeps the duplicate rule, the 2000-card limit and the student lock.
  - `conversation`: the new endpoint, and `inFlashcards` in `FeedbackResponse`.
- **Order:** change 20 must be archived before this one, because this change adds to its capability.
- **Frontend:** change 21 in educare-web adds the buttons to the feedback and the "IA" mark on cards.
