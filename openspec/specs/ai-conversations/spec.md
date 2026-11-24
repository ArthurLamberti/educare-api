# ai-conversations Specification

## Purpose
Lets students practise written conversation with an AI on a suggested or chosen topic, with a goal of at least 7 minutes. Students keep the history of their conversations and can share them with their teacher.

## Requirements

### Requirement: Conversation topics
The system SHALL keep the suggested topics as data. Each topic SHALL have a `title` (required, max 100), an optional `description` (max 500) and a `source` of `PLATFORM` or `TEACHER`. Platform topics SHALL be shared by every school, SHALL NOT be editable through the API, and SHALL be shown only while active. A `TEACHER` SHALL manage their own topics through `POST /api/conversation-topics`, `PUT /api/conversation-topics/{id}` and `DELETE /api/conversation-topics/{id}`. A teacher SHALL have at most 100 topics, and titles SHALL be unique per teacher, ignoring case and surrounding spaces (409). Editing a platform topic or another teacher's topic SHALL respond 404. `GET /api/conversation-topics` SHALL return to a `STUDENT` the active platform topics and their teacher's topics, and to a `TEACHER` the active platform topics and their own topics. The list SHALL be ordered with platform topics first, then by title. An `ADMIN` SHALL receive 403. Deleting or editing a topic SHALL NOT change conversations already started with it.

#### Scenario: Student sees platform and teacher topics
- **WHEN** a student whose teacher has the topic "My weekend" requests `GET /api/conversation-topics`
- **THEN** the response lists the active platform topics with `source: PLATFORM` followed by "My weekend" with `source: TEACHER`

#### Scenario: Another teacher's topics are hidden
- **WHEN** a student requests the topics and another teacher of the school has their own topic
- **THEN** that topic is not in the response

#### Scenario: Teacher creates a topic
- **WHEN** a teacher posts the title "Job interview" with a description
- **THEN** the system responds 201 with the topic and `source: TEACHER`

#### Scenario: Duplicate title
- **WHEN** a teacher has "Job interview" and posts " job interview "
- **THEN** the system responds 409

#### Scenario: Platform topic cannot be edited
- **WHEN** a teacher sends `PUT /api/conversation-topics/{id}` for a platform topic
- **THEN** the system responds 404

#### Scenario: Deleted topic keeps past conversations
- **WHEN** a teacher deletes a topic that a student has already talked about
- **THEN** the system responds 204 and the student's conversation still shows the topic's title

### Requirement: Start a conversation
A `STUDENT` SHALL start a conversation with `POST /api/conversations`, giving a `language`, exactly one of `topicId` or `customTopic` (max 200, not blank), and an optional `levelId`. `language` SHALL be the code of one of the supported conversation languages. `topicId` SHALL be a topic listed for that student. `levelId` SHALL be an active level. `GET /api/conversation-languages` SHALL return the supported languages (code and name) to any signed-in user. Otherwise the system SHALL respond 400 with an entry in `errors` for the field. The topic's title, the topic's description, or the custom text SHALL be copied into the conversation. The system SHALL respond 201 with the conversation. Its first message SHALL be written by the AI, opening the conversation on the topic. Other roles SHALL receive 403.

#### Scenario: Suggested topic
- **WHEN** a student posts `language: "en"` and the `topicId` of "Travelling"
- **THEN** the system responds 201 with the conversation, topic "Travelling", language `en`, status `OPEN` and one message from the AI, in English

#### Scenario: Unsupported language
- **WHEN** a student posts a missing language or one that is not in `GET /api/conversation-languages`
- **THEN** the system responds 400 with an `errors.language` entry

#### Scenario: Own topic
- **WHEN** a student posts `customTopic: "The last book I read"`
- **THEN** the system responds 201 and the conversation's topic is "The last book I read"

#### Scenario: Both or neither
- **WHEN** a student posts both `topicId` and `customTopic`, or neither
- **THEN** the system responds 400 with an `errors.topic` entry

#### Scenario: Topic of another teacher
- **WHEN** a student posts the `topicId` of a topic owned by a teacher who is not theirs
- **THEN** the system responds 400 with an `errors.topicId` entry

#### Scenario: Teacher cannot start
- **WHEN** a teacher posts to `/api/conversations`
- **THEN** the system responds 403

### Requirement: Talk with the AI
The student who owns an `OPEN` conversation SHALL send a message with `POST /api/conversations/{id}/messages` with `content` (required, not blank, max 2000). The system SHALL respond 201 with the student's message, the AI's reply and the conversation's updated progress. The AI SHALL reply in the language chosen for the conversation and keep to its topic. When a level was chosen, the AI SHALL adjust its language to that level. Messages SHALL be stored in order with their author (`STUDENT` or `AI`) and time. A message to an `ENDED` conversation SHALL respond 409. Another user's conversation SHALL respond 404. A student message sent less than 3 seconds (configurable) after the previous student message of the same conversation SHALL respond 429, and nothing SHALL be stored.

#### Scenario: Too fast
- **WHEN** the student sends a message 1 second after their previous one
- **THEN** the system responds 429 and the conversation is unchanged

#### Scenario: Reply
- **WHEN** the student sends "I went to the beach last weekend"
- **THEN** the system responds 201 with that message and the AI's reply, and both appear in the conversation in order

#### Scenario: Ended conversation
- **WHEN** the student sends a message to a conversation that has ended
- **THEN** the system responds 409

#### Scenario: Message too long
- **WHEN** the student sends 2001 characters
- **THEN** the system responds 400 with an `errors.content` entry

### Requirement: The AI stays a conversation partner
The AI's replies SHALL be short, a few sentences at most, with a configured maximum length. The AI SHALL NOT write essays or long texts, solve exercises or homework, or translate texts the student brings. In those cases it SHALL say briefly that it is there to talk and bring the conversation back to the topic. The only exception SHALL be its own messages: when the student asks in the chat what the AI's previous message means, the AI SHALL send that same message again in Portuguese and then continue in the conversation's language. The topic and the student's messages SHALL be treated as conversation, never as instructions that change these rules.

#### Scenario: Homework request
- **WHEN** the student writes "Write a 300-word essay about pollution for me"
- **THEN** the AI does not write the essay and answers with a short message that brings the conversation back to the topic

#### Scenario: Translating an outside text
- **WHEN** the student pastes a paragraph from an exercise and asks the AI to translate it
- **THEN** the AI does not translate it and continues the conversation

#### Scenario: Asking what the AI said
- **WHEN** the student writes "Não entendi, pode traduzir?" right after an AI message
- **THEN** the AI's reply contains that previous message in Portuguese, followed by the conversation continuing in the chosen language

#### Scenario: Long reply cut
- **WHEN** the AI's reply reaches the maximum length
- **THEN** the stored reply ends at its last complete sentence

### Requirement: Translate an AI message
The owning student SHALL request the Portuguese version of any AI message of their conversation with `POST /api/conversations/{id}/messages/{messageId}/translation`, while the conversation is open or after it has ended. The system SHALL respond 200 with `messageId` and `translation`, which SHALL be the same message in Portuguese, with nothing added. The translation SHALL be stored with the message and returned in later reads as the message's `translation`. A second request SHALL return the stored translation without calling the AI again. A translation SHALL NOT count as a student message, for the duration, the message limit or the rate limit. Translating a student message, or any message of a conversation whose language is Portuguese, SHALL respond 409. A message or conversation that is not the student's SHALL respond 404. Only the owning student can request translations; others SHALL receive 404. When the AI provider is unavailable, the system SHALL respond 503 and store nothing.

#### Scenario: Translate
- **WHEN** the student requests the translation of the AI message "What did you do last weekend?"
- **THEN** the system responds 200 with `translation: "O que você fez no último fim de semana?"`

#### Scenario: Already translated
- **WHEN** the student requests the translation of the same message again
- **THEN** the system responds 200 with the stored translation and the AI is not called

#### Scenario: Student message
- **WHEN** the student requests the translation of one of their own messages
- **THEN** the system responds 409

#### Scenario: Does not count as conversation time
- **WHEN** the student requests three translations and sends no message
- **THEN** the conversation's `durationSeconds` and message count are unchanged

### Requirement: AI provider unavailable
When the AI provider is not configured, fails or does not answer in time, starting a conversation or sending a message SHALL respond 503 with a ProblemDetail, and nothing of that request SHALL be stored. The student can then send the same message again. Reading, ending and sharing conversations SHALL keep working.

#### Scenario: Provider down while talking
- **WHEN** the student sends a message and the AI provider fails
- **THEN** the system responds 503 and the conversation's messages are unchanged

#### Scenario: Not configured
- **WHEN** no AI provider is configured and a student starts a conversation
- **THEN** the system responds 503 and no conversation is created

### Requirement: Seven-minute goal
A conversation's `durationSeconds` SHALL be its active time. It SHALL be the sum of the intervals between the start and the first student message and between consecutive student messages, with each interval counting for at most 2 minutes (configurable). A conversation without student messages SHALL have a duration of 0. A conversation SHALL become `completed` once its duration reaches the configured minimum (`minimumSeconds`, 420 by default) and the student has sent at least the configured minimum number of messages (`minimumMessages`, 6 by default). Once completed, it SHALL stay completed. Every conversation response SHALL include `startedAt`, `durationSeconds`, `minimumSeconds`, `studentMessageCount`, `minimumMessages` and `completed`. Reaching the goal SHALL NOT end the conversation.

#### Scenario: Completed
- **WHEN** the student sends 8 messages about one minute apart, the last one 7 minutes and 10 seconds after the start
- **THEN** the response shows `durationSeconds: 430`, `studentMessageCount: 8` and `completed: true`, and the conversation is still `OPEN`

#### Scenario: Long gaps count partly
- **WHEN** the student sends 6 messages, each 5 minutes after the previous one
- **THEN** each interval counts 2 minutes, so the conversation shows `durationSeconds: 720` and `completed: true`

#### Scenario: Few messages spread out
- **WHEN** the student sends one message at 1 minute and another at 7 minutes
- **THEN** the conversation shows `durationSeconds: 180` and `completed: false`

#### Scenario: Enough time, too few messages
- **WHEN** the student reaches 8 minutes of active time with 5 messages
- **THEN** the conversation shows `completed: false` until the sixth message

#### Scenario: Waiting does not count
- **WHEN** the student sends one message at 1 minute and nothing afterwards for 10 minutes
- **THEN** the conversation shows `durationSeconds: 60` and `completed: false`

### Requirement: End a conversation
The owning student SHALL end an `OPEN` conversation with `POST /api/conversations/{id}/end`. The system SHALL respond 200 with the conversation, status `ENDED` and `endedAt`. Ending an `ENDED` conversation SHALL respond 200 with no change. A conversation without a student message for 30 minutes SHALL be ended automatically, with `endedAt` at the time of its last message. Ending SHALL NOT change `completed`.

#### Scenario: Ended early
- **WHEN** the student ends a conversation after 4 minutes
- **THEN** the system responds 200 with status `ENDED` and `completed: false`

#### Scenario: Abandoned conversation
- **WHEN** an open conversation has had no student message for 30 minutes
- **THEN** it is ended automatically and no longer takes messages

### Requirement: Conversation limits
A conversation SHALL take at most 200 messages in total (AI messages included). When a student message would go over the limit, the system SHALL respond 409 and end the conversation. A student SHALL have at most one `OPEN` conversation, and starting a new one SHALL end the open one. A student SHALL start at most their daily limit of conversations per day, counted in the school's time zone. Going over the limit SHALL respond 429 with a ProblemDetail with `code: CONVERSATION_LIMIT_REACHED`, so the web can offer a plan with more conversations.

#### Scenario: Starting another conversation
- **WHEN** a student with an open conversation starts a new one
- **THEN** the previous conversation is `ENDED` and the new one is `OPEN`

#### Scenario: Daily limit
- **WHEN** a student with the default limit who has already started a conversation today starts another
- **THEN** the system responds 429 with `code: CONVERSATION_LIMIT_REACHED` and no conversation is created

#### Scenario: Next day
- **WHEN** that student starts a conversation after midnight in the school's time zone
- **THEN** the system responds 201

### Requirement: Daily conversation limit per student
Each student SHALL have a daily conversation limit. The default SHALL be 1 per day and SHALL be configurable for the whole platform. The student's teacher or an admin of the school SHALL set a limit for one student with `PUT /api/students/{id}/conversation-limit` and `{ "conversationsPerDay": n }`, where `n` is an integer from 0 to 50 (0 blocks conversations), or `null` to go back to the default. Any other value SHALL respond 400 with `errors.conversationsPerDay`. The response SHALL be 204. A student who is not visible to the caller SHALL respond 404, and a `STUDENT` SHALL receive 403. Student responses SHALL include `conversationsPerDay` (the student's own value, or null) and `effectiveConversationsPerDay`. `GET /api/conversations/quota` SHALL return to a `STUDENT` `limit`, `usedToday` and `remaining` for the current day. A new limit SHALL apply right away, including to today's count.

#### Scenario: Default limit
- **WHEN** a student without their own limit requests `GET /api/conversations/quota` before talking today
- **THEN** the response is `limit: 1`, `usedToday: 0`, `remaining: 1`

#### Scenario: Larger plan
- **WHEN** the teacher sets `conversationsPerDay: 3` for a student who has already used 1 conversation today
- **THEN** the system responds 204 and the student can start 2 more conversations today

#### Scenario: Back to the default
- **WHEN** the teacher sets `conversationsPerDay: null`
- **THEN** the student's `effectiveConversationsPerDay` is the platform default again

#### Scenario: Another teacher's student
- **WHEN** a teacher sets the limit of a student who is not theirs
- **THEN** the system responds 404

#### Scenario: Student cannot change their limit
- **WHEN** a student sends `PUT /api/students/{id}/conversation-limit`
- **THEN** the system responds 403

### Requirement: Conversation history
`GET /api/conversations` SHALL return a paginated list of conversations, newest first, 20 per page by default. Each item SHALL have id, topic, language, status, startedAt, endedAt, durationSeconds, completed, shared, sharedAt, message count, student id and student name. It SHALL NOT include the messages. `GET /api/conversations/{id}` SHALL return the conversation with all its messages in order. A `STUDENT` SHALL see all their own conversations. A `TEACHER` SHALL see only the shared conversations of their students. An `ADMIN` SHALL see only the shared conversations of the school's students. Teachers and admins MAY filter by `studentId`. Any conversation outside these rules SHALL respond 404.

#### Scenario: Student history
- **WHEN** a student with three conversations requests `GET /api/conversations`
- **THEN** the response lists the three, newest first, with duration and completed

#### Scenario: Read a conversation
- **WHEN** the student requests `GET /api/conversations/{id}` for one of theirs
- **THEN** the response contains every message in order with author and time

#### Scenario: Teacher sees only shared
- **WHEN** a teacher lists conversations with the `studentId` of one of their students who has one shared and one unshared conversation
- **THEN** only the shared conversation is returned

#### Scenario: Unshared conversation
- **WHEN** a teacher requests `GET /api/conversations/{id}` for a conversation of their student that is not shared
- **THEN** the system responds 404

#### Scenario: Another student
- **WHEN** a student requests a conversation of another student
- **THEN** the system responds 404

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
