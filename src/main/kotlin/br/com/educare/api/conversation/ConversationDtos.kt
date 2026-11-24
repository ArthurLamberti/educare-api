package br.com.educare.api.conversation

import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size
import java.time.Instant

data class StartConversationRequest(
    /** A code from `GET /api/conversation-languages`. */
    val language: String? = null,
    /** A suggested topic; exactly one of [topicId] and [customTopic]. */
    val topicId: Long? = null,
    @field:Size(max = 200)
    val customTopic: String? = null,
    val levelId: Long? = null,
)

data class SendMessageRequest(
    @field:NotBlank @field:Size(max = 2000)
    val content: String,
)

data class ConversationLevel(val id: Long, val code: String, val name: String)

/** A conversation without its messages, with its progress towards the goal. */
data class ConversationResponse(
    val id: Long,
    val topic: String,
    val topicDescription: String?,
    val topicSource: ConversationTopicSource,
    val topicId: Long?,
    val language: String,
    val level: ConversationLevel?,
    val status: ConversationStatus,
    val startedAt: Instant,
    val endedAt: Instant?,
    /** Conversation time so far (see `educare.conversation.max-gap`). */
    val durationSeconds: Int,
    val minimumSeconds: Long,
    val studentMessageCount: Int,
    val minimumMessages: Int,
    val completed: Boolean,
    val completedAt: Instant?,
    val messageCount: Int,
    val shared: Boolean,
    val sharedAt: Instant?,
    val studentId: Long,
    val studentName: String,
)

data class MessageResponse(
    val id: Long,
    val position: Int,
    val author: Author,
    val content: String,
    /** Portuguese version of an AI message, once the student asked for it. */
    val translation: String?,
    val createdAt: Instant,
)

data class ConversationDetailResponse(
    val conversation: ConversationResponse,
    val messages: List<MessageResponse>,
)

/** The student's message, the AI's reply and the updated progress. */
data class SendMessageResponse(
    val message: MessageResponse,
    val reply: MessageResponse,
    val conversation: ConversationResponse,
)

data class TranslationResponse(val messageId: Long, val translation: String)

/** Conversations the student can still start today. */
data class ConversationQuotaResponse(val limit: Int, val usedToday: Int, val remaining: Int)

fun ConversationMessage.toResponse() =
    MessageResponse(requireNotNull(id), position, author, content, translation, createdAt)

fun Conversation.toResponse(properties: ConversationProperties) = ConversationResponse(
    id = requireNotNull(id),
    topic = topicTitle,
    topicDescription = topicDescription,
    topicSource = topicSource,
    topicId = topicId,
    language = language,
    level = level?.let { ConversationLevel(requireNotNull(it.id), it.code, it.name) },
    status = status,
    startedAt = startedAt,
    endedAt = endedAt,
    durationSeconds = activeSeconds,
    minimumSeconds = properties.minimumDuration.seconds,
    studentMessageCount = studentMessageCount,
    minimumMessages = properties.minimumMessages,
    completed = completed,
    completedAt = completedAt,
    messageCount = messageCount,
    shared = sharedAt != null,
    sharedAt = sharedAt,
    studentId = requireNotNull(student.id),
    studentName = student.user.name,
)
