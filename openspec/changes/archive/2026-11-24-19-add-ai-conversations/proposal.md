# Proposal: Conversation practice with an AI

## Why
Students only speak the language during lessons. A written conversation with an AI between lessons gives them
regular practice on topics they choose, and gives the teacher a view of how they write when nobody corrects
them. The goal is at least 7 minutes of conversation per session.

## What Changes
- **Topics.** A list of suggested topics, kept as data: the platform's topics (the same in every school) plus
  each teacher's own topics, which only their students see. A teacher manages their topics (title required, max
  100; description optional, max 500; at most 100 per teacher; deleting one does not affect past
  conversations). `GET /api/conversation-topics` returns to a student the platform's active topics and their
  teacher's topics.
- **Start a conversation.** A student chooses the `language` of the conversation from the supported languages
  (`GET /api/conversation-languages`). They post either a `topicId` or their own `customTopic` (max 200), never
  both, and optionally a `levelId` (CEFR scale from change 16) to adjust the language. The topic is copied into the
  conversation. The AI writes the first message.
- **Talk.** The student sends a message (max 2000) and gets the AI's reply in the same response. Text only. If
  the AI is not available, the student's message is not saved and the system responds 503, so the student can
  send it again.
- **7-minute goal, counted as active time.** The duration adds up the intervals between the start and the
  student's messages, but each interval counts for at most 2 minutes. Spreading a few messages over 7 minutes
  therefore does not reach the goal. The conversation becomes `completed` at 7 minutes of active time *and* at
  least 6 student messages (both configurable). The student can end it earlier, and it then stays not
  completed. They can also keep talking after the goal. Responses carry `durationSeconds`, `minimumSeconds`,
  `studentMessageCount`, `minimumMessages` and `completed`, so the web can show the progress.
- **Guardrails against misuse.** Replies are short (an output limit, not just an instruction). The AI does not
  write essays, solve homework or translate outside texts, and brings the conversation back to the topic. A
  student message less than 3 seconds after the previous one answers 429.
- **Translation of the AI's messages.** The student can ask for the Portuguese version of any AI message, with a
  button (`POST /api/conversations/{id}/messages/{messageId}/translation`, stored so a second request is free)
  or by asking in the chat, where the AI repeats its previous message in Portuguese and goes on in the chosen
  language. Translations do not count as conversation time or messages.
- **Ending.** The student ends a conversation (`POST /api/conversations/{id}/end`). A conversation with no
  student message for 30 minutes is ended automatically. An ended conversation takes no more messages.
- **Limits (cost control).** At most 200 messages per conversation, at most one open conversation per student
  (starting a new one ends the open one) and a daily conversation limit per student.
- **Daily limit per student.** By default 1 conversation per day (a platform setting). The student's teacher or
  an admin can give one student another limit (`PUT /api/students/{id}/conversation-limit`, 0-50, or null to
  use the default), for example after the student buys a plan with more conversations. Going over the limit
  answers 429 with `code: CONVERSATION_LIMIT_REACHED`, and `GET /api/conversations/quota` shows what is left
  today. Selling plans is not part of this change; it only provides the per-student limit that a plan will set.
- **History.** The student lists their conversations (newest first, paginated, with topic, duration, completed
  and shared) and reads any of them in full.
- **Share with the teacher.** The student shares an ended conversation with their teacher, or stops sharing it.
  The teacher, and the school's admins, list and read only shared conversations of their students
  (`studentId` filter). Everything else answers 404.
- **AI provider behind an interface.** `ConversationAi` hides the provider, like `VirtualRoomProvider` does for
  LiveKit. The first implementation uses Claude through the official Java SDK. The model and key come from
  configuration, and without a key the conversation endpoints answer 503.

### Non-goals
- Voice (speech-to-text / text-to-speech): may come in a later change on top of the same conversations.
- Streaming the reply word by word: the web calls the API from its server, so a full reply per request is enough
  for now.
- Corrections or grading by the AI, and teacher comments on a shared conversation.
- Deleting conversations, and admin-managed school topics.
- Plans, payments and billing: a later change will set the per-student limit when a plan is bought.

## Capabilities

### New Capabilities
- `ai-conversations`: conversation topics (platform and teacher), starting a conversation, messages with AI
  replies, guardrails, translation of AI messages, the 7-minute goal, ending, limits, history, sharing with the teacher, and the provider being
  unavailable.

### Modified Capabilities
_None._

## Impact
- Depends on change 16 (levels).
- New package `br.com.educare.api.conversation`.
- Migration V23: `students.conversations_per_day` (nullable), `platform_conversation_topics` (seeded) and
  `conversation_topics` (teachers'), sharing one id sequence, `conversations`, `conversation_messages`.
- New dependency `com.anthropic:anthropic-java`. New settings `educare.conversation.*` and
  `educare.ai.claude.*` (`EDUCARE_ANTHROPIC_API_KEY`, `EDUCARE_AI_MODEL`). The key must be added to the deploy
  secrets.
- Running cost per message sent to the AI provider (see design).
- Web (educare-web change 19): topic picker, chat screen with the 7-minute counter, history, share toggle,
  teacher's view of shared conversations, and the teacher's topic management.
