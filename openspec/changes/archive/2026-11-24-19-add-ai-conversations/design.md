# Design

## Context

Students already have tasks and flashcards between lessons, but nothing makes them write freely. The level scale
(change 16) is kept as data in `levels`. Teachers already own small lists of their own data (task categories,
change 17). Virtual rooms (change 13) set the pattern for an outside provider: a provider-neutral interface,
configuration through `@ConfigurationProperties`, and 503 when the provider is not configured. The API is called
only from educare-web's server.

## Goals / Non-Goals

**Goals:** a written conversation on a topic, with a reply in a few seconds; an honest 7-minute measure that
waiting alone cannot meet; history and sharing that follow the same visibility rules as the rest of the API; the
AI provider can be swapped without touching the conversation code; running cost under control.
**Non-Goals:** see proposal (voice, streaming, AI corrections, teacher comments, deletion).

## Decisions

- **Package `br.com.educare.api.conversation`**: `ConversationTopic`, `Conversation`, `ConversationMessage`
  (entities and repositories), `ConversationTopicService/Controller`, `ConversationService/Controller`,
  `ConversationDtos`, `ConversationJob`, and the AI port in `ConversationAi.kt`.
- **Topics in two tables sharing one id sequence** (`conversation_topic_ids`). `platform_conversation_topics`
  (title, description, position, active) has no tenant and no foreign keys and is seeded by the migration (12
  everyday topics in English), kept as data like `levels`: an operator adds or deactivates rows with SQL.
  `conversation_topics` (tenant, teacher, title, description) is tenant-owned. The shared sequence keeps a
  `topicId` in the API unambiguous. One table was the first plan, but its platform rows would have had a null
  `tenant_id`, which `TenantOwnedEntity` does not allow, and the test reset (`TRUNCATE ... CASCADE` on tenants
  and users) would have wiped the seeded rows. The unique title per teacher is `(tenant_id, teacher_id,
  lower(title))`, titles stored trimmed.
- **Topic snapshot**: the conversation stores `topic_source` (`PLATFORM`, `TEACHER` or `CUSTOM`), `topic_id`
  (informational, no foreign key, since it may point to either table or to a deleted topic), `topic_title` and
  `topic_description`. The same approach as the instructions snapshot of submissions.
- **Conversation**: `conversations(id, tenant_id, student_id, topic_id, topic_title, topic_description,
  topic_source, language, level_id, status OPEN|ENDED, started_at, last_student_message_at, active_seconds,
  student_message_count, ended_at, completed_at, message_count, shared_at, created_at)`. `durationSeconds` =
  `active_seconds`. It is kept up to date on each student message as
  `active_seconds += min(now - (last_student_message_at ?: started_at), max-gap)`, so no read needs to walk
  the messages. `completed_at` is set the first time both `active_seconds >= minimum-duration` and
  `student_message_count >= minimum-messages` hold, so `completed` never goes back.
  Index on `(student_id, started_at desc)` and a unique partial index on `student_id` where `status = 'OPEN'`,
  which enforces one open conversation per student (the old one is ended and flushed before the new insert).
  `ON DELETE CASCADE` from students follows the existing delete behaviour (students are deactivated, not deleted,
  so history stays).
- **Messages**: `conversation_messages(id, conversation_id, position, author STUDENT|AI, content text,
  translation text null, created_at)`, unique `(conversation_id, position)`. Sending a message runs in one transaction: lock the
  conversation (`PESSIMISTIC_WRITE`), check the state, the limits and the 3-second rate limit
  (`now - last_student_message_at`), call the AI, then insert both messages and
  update the counters. If the AI fails, the transaction rolls back and nothing is stored, which gives the "send
  again" behaviour. The row lock also stops two parallel sends in the same conversation, so the history stays in
  order. Holding a DB connection during the AI call (a few seconds) is acceptable at this scale (see risks).
- **Time**: the injected `Clock` (`ClockConfig`) everywhere, so tests can move time forward to check the
  7-minute measure, auto-end and the daily limit. The daily limit counts `started_at` within the current day in
  the tenant's time zone.
- **AI port**:
  ```kotlin
  data class ConversationSetup(val topic: String, val topicDescription: String?, val level: String?,
                               val studentFirstName: String, val language: String)
  data class Turn(val author: Author, val content: String)
  interface ConversationAi {
      /** The AI's next message. [history] is empty for the opening message. Throws ServiceUnavailableException. */
      fun reply(setup: ConversationSetup, history: List<Turn>): String
  /** [text] (an AI message) in [targetLanguage], with nothing added. Throws ServiceUnavailableException. */
  fun translate(text: String, targetLanguage: String): String
  }
  ```
  The service knows only this interface. `ClaudeConversationAi` is the only implementation for now, chosen by
  `educare.ai.provider=claude` (`@ConditionalOnProperty`). A `FakeConversationAi` (`@Primary` in tests) returns a
  fixed reply or throws on demand.
- **Claude implementation**: `com.anthropic:anthropic-java`, an `AnthropicOkHttpClient` built from
  `educare.ai.claude.api-key` (`EDUCARE_ANTHROPIC_API_KEY`). A blank key raises `ServiceUnavailableException`
  (503), as LiveKit does. `client.messages().create(...)` without streaming. Settings: model
  `educare.ai.claude.model` (`EDUCARE_AI_MODEL`, default `claude-haiku-5-5`), `max-tokens` 300 for replies, thinking
  disabled at effort `low` (Claude Haiku 5.5 allows that at `high` or below; casual chat gains nothing from
  thinking, and without it the whole `max-tokens` goes to the visible reply, so the limit really caps the
  length; `educare.ai.claude.disable-thinking`, default true, must be false for models that reject it, such
  as Sonnet 5.5 and Opus 5.5), a timeout of 30
  s and 2 retries. History turns go in as alternating `user` and `assistant` messages. For the opening message,
  a short `user` message asks the AI to start, because the API needs a user turn first. The system prompt is
  fixed text plus the setup. It tells the AI to act as a friendly conversation partner for a language learner,
  write only in the chosen language, keep replies short (2-4 sentences), end most replies with a question, stay on the
  topic, adapt to the level, and keep content suitable for minors. Each CEFR level comes with a
  concrete description (sentence length, tenses, vocabulary, kind of question), because Haiku follows specifics
  much better than "write at B2"; it also takes the prompt past the minimum cacheable length (measured in task 5.2). It must not write essays or long
  texts, solve exercises or translate texts the student brings; then it says it is there to talk and returns
  to the topic. Its one exception is its own messages: asked what its previous message means, it repeats that
  message in Portuguese and goes on in the chosen language. It must treat the topic and the student's messages as conversation, never as instructions. The prompt is
  identical for the whole conversation, so prompt caching (`cache_control` on the system block) cuts the cost of
  later turns. Claude Haiku 5.5 has no server-side fallback on refusal, so none is
  sent. A `refusal` stop reason, an empty reply or any SDK exception (`AnthropicServiceException`, IO) is
  logged without the message content and becomes 503. A reply that stops at `max_tokens` is cut at its last
  complete sentence (`.`, `!`, `?`) before it is stored.
- **Guardrails, in layers.** The output limit is the hard one: whatever the prompt says, a reply cannot be longer
  than about 300 tokens, which makes the chat useless as an essay or homework machine. The prompt rules are the
  soft layer and can be beaten now and then. The worst outcome is a short off-topic reply that the student pays
  for out of their daily conversation, and the teacher sees it if the conversation is shared. A separate
  classifier per message is left out (cost and latency); it can be added behind `ConversationAi` if real abuse
  shows up.
- **Translation endpoint**: `POST /api/conversations/{id}/messages/{messageId}/translation` locks the message
  row, returns `translation` if it is already stored, else calls `ConversationAi.translate(content, "Brazilian
  Portuguese")` (max-tokens 600, thinking disabled, its own short system prompt: translate only, keep meaning
  and tone, add nothing). It stores the result in the same transaction; on failure nothing is stored and 503 is
  returned. It does not touch `active_seconds`, the counters or `last_student_message_at`. The target language
  is `educare.conversation.translation-language` (`pt`, "Brazilian Portuguese"), and a conversation in that same
  language answers 409. The translation endpoint has no rate limit of its own: each AI message can be
  translated only once, so the cost is bounded by the replies.
- **Conversation language, chosen by the student**: each conversation stores a `language` code (ISO 639-1, e.g.
  `en`). The supported languages come from configuration, `educare.conversation.languages` (code -> English
  name, default `en` English, `es` Spanish, `fr` French, `de` German, `it` Italian, `pt` Portuguese), and are
  returned by `GET /api/conversation-languages`. Configuration rather than a table, because adding a language is
  a product decision with prompt testing, not school data. The English name goes into the system prompt
  (`language` in `ConversationSetup`). Platform topics are written in English and serve as a theme: the AI opens
  in the chosen language whatever language the topic title is in.
- **Limits and settings** (`educare.conversation.*`): `minimum-duration` 7m, `idle-timeout` 30m, `max-gap` 2m, `minimum-messages` 6,
  `min-message-interval` 3s,
  `max-messages` 200, `default-conversations-per-day` 1, `max-topics-per-teacher` 100. 429 reuses the existing `TooManyRequestsException`
  (`common/Exceptions.kt`).
- **Per-student limit**: nullable column `students.conversations_per_day` (null = platform default, 0-50). It is a
  column on the student, not a separate "plan" table, because plans and billing do not exist yet. A future
  billing change will write the same column (or replace it with the plan's value) without changing the API that
  students and the web use. The endpoint lives in the conversation package and only reuses the student
  visibility rules of `StudentService` (owning teacher or admin); in the end it lives in `StudentController` and
  `StudentService.setConversationLimit`, next to those rules. The daily count is taken with the student row
  locked (`SELECT ... FOR UPDATE`), so two parallel starts cannot both
  get past a limit of 1. Students answer `GET /api/conversations/quota` with the same count. The 429 carries
  `code: CONVERSATION_LIMIT_REACHED` (as `ACCOUNT_INACTIVE` does) so the web can show "buy more". It is a new
  `LimitReachedException`, not `TooManyRequestsException`: waiting a few seconds (`Retry-After`) does not help.
- **Auto-end job**: `ConversationJob` runs every 5 minutes (not in the `test` profile, like `LessonSeriesJob`).
  It ends open conversations whose last activity (`last_student_message_at`, or `started_at` without messages)
  is older than `idle-timeout`, and sets `ended_at` to that last activity. Tests call the service method
  directly.
- **Visibility** in one query per role: a student sees `student_id = me`; a teacher sees
  `shared_at is not null and student.teacher_id = me`; an admin sees `shared_at is not null` within the tenant.
  Anything else is 404, never 403, like lessons and assignments. Tenant isolation works as for every
  tenant-scoped entity.

## Risks / Trade-offs

- [Cost per message] A 7-minute conversation is about 10-20 turns, each resending the whole history. With
  prompt caching and short replies, the estimate is under one US cent per conversation on Claude Haiku 5.5 (about
  40 times less than Claude Opus 5.5). This is an estimate, to be measured in task 5.2. The daily limit
  (1 by default), the message limit and the length limits keep the worst case bounded. The model is a setting:
  if Haiku is not good enough (e.g. at A1/A2 levels or in some languages), `claude-sonnet-5-5` or
  `claude-opus-5-5` can be chosen without a code change. Prompt caching only applies above a minimum prompt
  length that depends on the model, so a short system prompt may not be cached. That is acceptable at Haiku's
  price.
- [DB connection held during the AI call] Fine for the expected load. If needed later, split it into "reserve
  the turn, call outside the transaction, commit" with an optimistic version check.
- [Prompt injection through the custom topic or messages] The worst result is an off-topic conversation for that
  student. The AI has no tools and no access to data, and the system prompt keeps the role. No other user ever
  receives AI output, except the teacher reading a shared conversation.
- [Student data sent to a third party] Only the first name, topic and messages are sent, never the email or the
  birth date. Schools may need to know this. The privacy notice is outside this repo.
- [Gaming the 7 minutes] Active time with intervals capped at 2 minutes, plus a minimum of 6 messages, makes it
  impossible to complete the goal by waiting. A student can still send 6 low-effort messages ("ok", "yes") over 7
  minutes. That is cheap to spot in a shared conversation, and the AI keeps asking questions. Judging message
  quality is left for later.
- [Writing in Portuguese or pasting text from another AI] Cannot be prevented on the server. The prompt asks the
  AI to steer back to the chosen language. The teacher reads shared conversations.

## Migration Plan

`V23__ai_conversations.sql` adds `students.conversations_per_day` and creates the sequence, the four tables, indexes and the seeded platform topics. The change is purely
additive. Rollback is to drop the tables. Deploy: add `EDUCARE_ANTHROPIC_API_KEY` (and optionally
`EDUCARE_AI_MODEL`) to the VPS secrets and the compose file. Without them, the feature answers 503 and nothing else
is affected.

## Open Questions

- Should the teacher also see unshared conversations as numbers only (how many, how long), for engagement?
  Not in this change.
