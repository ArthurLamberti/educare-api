package br.com.educare.api.conversation

import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotEmpty
import jakarta.validation.constraints.NotNull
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

data class ReviewRequest(
    @field:NotNull @field:NotBlank @field:Size(max = 4000)
    val comment: String? = null,
    /** Required when the conversation has AI feedback; null otherwise. */
    val aiFeedbackVerdict: AiFeedbackVerdict? = null,
    /** Required with [AiFeedbackVerdict.HAS_ISSUES]. */
    @field:Size(max = 2000)
    val aiFeedbackNotes: String? = null,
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
    val hasFeedback: Boolean,
    /** Student messages an ended conversation needs for AI feedback. */
    val minimumFeedbackMessages: Int,
    val reviewStatus: ReviewStatus,
    val reviewRequestedAt: Instant?,
)

/** The AI's feedback; [generatedBy] is always `AI`, so every client can label it. */
data class FeedbackResponse(
    val strengths: List<String>,
    val mistakes: List<FeedbackMistake>,
    val vocabulary: List<VocabularyItemResponse>,
    val tip: String,
    val estimatedLevel: String?,
    val generatedBy: String,
    val model: String,
    val createdAt: Instant,
)

/** A suggested word; [inFlashcards] when the student already has a card with this front. */
data class VocabularyItemResponse(val term: String, val meaning: String, val example: String, val inFlashcards: Boolean)

/** Positions in the feedback's vocabulary to turn into the student's flashcards. */
data class VocabularyCardsRequest(
    @field:NotEmpty @field:Size(max = 20)
    val items: List<Int>? = null,
)

/** The human review: requested by the student, written by the teacher ([comment] and the rest null until then). */
data class ReviewResponse(
    val status: ReviewStatus,
    val requestedAt: Instant?,
    val comment: String?,
    val aiFeedbackVerdict: AiFeedbackVerdict?,
    val aiFeedbackNotes: String?,
    val reviewerName: String?,
    val reviewedAt: Instant?,
    val updatedAt: Instant?,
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
    /** Null until the student asks for it. */
    val feedback: FeedbackResponse? = null,
    /** Null when no review was ever requested or written. */
    val review: ReviewResponse? = null,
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
    hasFeedback = feedbackAt != null,
    minimumFeedbackMessages = properties.feedbackMinStudentMessages,
    reviewStatus = reviewStatus,
    reviewRequestedAt = reviewRequestedAt,
)
