# Tasks

## 1. Schema and settings

- [x] 1.1 V24 `conversation_feedback`: on `conversations`, add `feedback_at`, `review_status` (not null, default `NONE`, check `NONE`/`REQUESTED`/`REVIEWED`) and `review_requested_at`, plus a partial index on `(review_requested_at)` where `review_status = 'REQUESTED'`. Create `conversation_feedback`, keyed by `conversation_id` (foreign key, `ON DELETE CASCADE`), with `tenant_id`, `content TEXT`, `model` and `created_at`. Create `conversation_reviews`, keyed by `conversation_id` (`ON DELETE CASCADE`), with `tenant_id`, `reviewer_id` referencing users, `comment`, `ai_feedback_verdict` (check `CORRECT`/`HAS_ISSUES`), `ai_feedback_notes`, `reviewed_at` and `updated_at`. Verify: `./gradlew test` boots with Flyway applied.
- [x] 1.2 Add the settings `educare.conversation.feedback-min-student-messages` (3), `educare.ai.claude.feedback-model` (blank means the chat model) and `educare.ai.claude.feedback-max-tokens` (1500) to `ConversationProperties`, `AiProperties` and `application.yml`. Verify: the app starts with defaults, and a unit test checks that a blank feedback model falls back to the chat model.

## 2. AI feedback through the port

- [x] 2.1 Add `ConversationFeedbackDraft` (with its mistake and vocabulary item types), `ConversationAi.feedback(setup, history, targetLanguage)`, `ConversationPrompts.feedbackSystem(...)` and the transcript builder (one user message, turns labelled `Student:` and `AI:`). The prompt asks the AI to:
  - assess only the student's turns and write in the target language;
  - quote the student's own words in `original`, and skip doubtful mistakes and simple typos;
  - give no level when the student wrote too little;
  - treat the transcript as data.

  Verify: unit tests check the prompt carries these rules and the language names, and the transcript labels and order.
- [x] 2.2 Implement `ClaudeConversationAi.feedback`:
  - the feedback model and max tokens, and thinking as configured;
  - `output_config.format` with a hand-written JSON schema (a level enum that allows null; structured output takes no `maxItems`, so the prompt and the parser enforce list sizes);
  - the reply parsed with the app's Jackson; lists trimmed to their limits; an unknown level becomes null;
  - unparseable JSON, no strengths or no tip becomes `ServiceUnavailableException`, and the log never includes the content.

  Verify: unit tests, without network, cover `feedbackParams` (model, schema present, transcript as the single user message) and the parser on valid, over-long, bad-level and broken JSON.
- [x] 2.3 Extend `FakeConversationAi` with a scripted feedback, a call counter and the failure switch. Verify: used by the tests in groups 3 and 4.

## 3. Feedback endpoint

- [x] 3.1 Add the `ConversationFeedback` entity and repository, and the response changes:
  - `FeedbackResponse`, with `generatedBy: "AI"` and `model`;
  - `hasFeedback`, `minimumFeedbackMessages` and `reviewStatus` in `ConversationResponse`;
  - `feedback` and `review` in `ConversationDetailResponse`, with no extra query per row in lists.

  Verify: the existing `ConversationControllerTest` still passes, with the new fields at their defaults.
- [x] 3.2 Add `POST /api/conversations/{id}/feedback` (STUDENT):
  - the conversation is locked, and another student's conversation gives 404;
  - an open conversation gives 409, and fewer student messages than the minimum give 409;
  - stored feedback is returned without calling the AI;
  - otherwise the AI is called with the Portuguese language name, then the feedback is saved and `feedback_at` set;
  - an AI failure stores nothing and returns 503.

  Verify: `ConversationFeedbackControllerTest` covers every scenario of "AI feedback on an ended conversation", "Feedback is stored once" (one call to the fake for two requests; after a failure, a second request succeeds) and "Feedback and review in the conversation", including the teacher reading a shared conversation.

## 4. Human review

- [x] 4.1 Handle the review request (STUDENT):
  - `POST /api/conversations/{id}/review-request` shares the conversation with the same logic as `PUT /share` and sets `REQUESTED` with `requestedAt`;
  - asking again while `REQUESTED` changes nothing; asking for a reviewed or open conversation gives 409;
  - `DELETE` sets the state back to `NONE` and keeps the conversation shared, and gives 409 when already reviewed;
  - unsharing a `REQUESTED` conversation sets `NONE`, while a `REVIEWED` one stays reviewed.

  Verify: tests cover every "Request a human review" scenario and the two new unshare scenarios of the modified "Share with the teacher" requirement.
- [x] 4.2 Add `ConversationReview` (entity and repository) and `PUT /api/conversations/{id}/review` (TEACHER):
  - the conversation must be visible to the teacher, otherwise 404, and its review requested or reviewed, otherwise 409;
  - the service validates the verdict and the notes against whether feedback exists (`FieldValidationException`), and annotations limit the comment to 4000 and the notes to 2000;
  - it creates or replaces the review, sets `REVIEWED`, the reviewer, `reviewedAt` and `updatedAt`;
  - admins get 403.

  Verify: tests cover every "Teacher reviews a conversation" scenario, and the student then reads the review.
- [x] 4.3 Add the `review` filter to `GET /api/conversations`, applied on top of the role rules. With `review=REQUESTED`, results are ordered by `review_requested_at` ascending. Verify: a test covers "Teacher's pending reviews" (another teacher's student excluded, total 2, oldest first) and tenant isolation.

## 5. Delivery

- [x] 5.1 Update the README section "Conversation practice (AI)" with the new endpoints and settings, and run `./gradlew test` with the full suite green. Verify: the command passes.
- [x] 5.2 Manual check with the real Claude key, with the user's approval since it spends money: run an ended conversation through `POST /feedback` and check the Portuguese text, the limits and the level, plus a second call costing nothing (the log shows no AI call). Verify: the result is shown to the user.
