package br.com.educare.api.conversation

import br.com.educare.api.level.Level
import br.com.educare.api.student.Student
import br.com.educare.api.tenant.TenantOwnedEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.FetchType
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.ManyToOne
import jakarta.persistence.Table
import java.time.Duration
import java.time.Instant

enum class ConversationStatus { OPEN, ENDED }

/** Where the teacher's review of a conversation stands. */
enum class ReviewStatus { NONE, REQUESTED, REVIEWED }

/** Where a conversation's topic came from. */
enum class ConversationTopicSource { PLATFORM, TEACHER, CUSTOM }

/**
 * A student's written conversation with the AI. The topic is a copy, so editing or deleting the suggested topic
 * changes nothing here. Progress towards the goal is kept up to date on every student message, so reading it
 * never needs the messages.
 */
@Entity
@Table(name = "conversations")
class Conversation(
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "student_id", nullable = false, updatable = false)
    val student: Student,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20, updatable = false)
    val topicSource: ConversationTopicSource,

    /** The suggested topic it was copied from; null for a custom topic. */
    @Column(updatable = false)
    val topicId: Long?,

    @Column(nullable = false, length = 200, updatable = false)
    val topicTitle: String,

    @Column(length = 500, updatable = false)
    val topicDescription: String?,

    /** Code from `educare.conversation.languages`. */
    @Column(nullable = false, length = 10, updatable = false)
    val language: String,

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "level_id", updatable = false)
    val level: Level?,

    @Column(nullable = false, updatable = false)
    val startedAt: Instant,

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long? = null,
) : TenantOwnedEntity() {

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    var status: ConversationStatus = ConversationStatus.OPEN
        protected set

    var lastStudentMessageAt: Instant? = null
        protected set

    /** Conversation time: intervals between student messages, each counted up to a maximum. */
    @Column(nullable = false)
    var activeSeconds: Int = 0
        protected set

    @Column(nullable = false)
    var studentMessageCount: Int = 0
        protected set

    /** All messages, the AI's included. */
    @Column(nullable = false)
    var messageCount: Int = 0
        protected set

    /** When the goal was first reached; never cleared. */
    var completedAt: Instant? = null
        protected set

    var endedAt: Instant? = null
        protected set

    var sharedAt: Instant? = null
        protected set

    /** When the AI feedback was generated; null until then. */
    var feedbackAt: Instant? = null
        protected set

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    var reviewStatus: ReviewStatus = ReviewStatus.NONE
        protected set

    var reviewRequestedAt: Instant? = null
        protected set

    val completed: Boolean get() = completedAt != null

    val open: Boolean get() = status == ConversationStatus.OPEN

    /** When the student last did something: their last message, or the start. */
    val lastActivityAt: Instant get() = lastStudentMessageAt ?: startedAt

    /** Position of the next message. */
    fun nextPosition(): Int = messageCount

    fun addAiMessage() {
        messageCount++
    }

    /**
     * Counts a student message sent [at]: the interval since the previous one (or the start) adds up to [maxGap];
     * the goal is reached with [minimumDuration] of conversation time and [minimumMessages] messages.
     */
    fun addStudentMessage(at: Instant, maxGap: Duration, minimumDuration: Duration, minimumMessages: Int) {
        val gap = Duration.between(lastActivityAt, at).coerceIn(Duration.ZERO, maxGap)
        activeSeconds += gap.seconds.toInt()
        studentMessageCount++
        messageCount++
        lastStudentMessageAt = at
        if (completedAt == null && activeSeconds >= minimumDuration.seconds && studentMessageCount >= minimumMessages) {
            completedAt = at
        }
    }

    /** Ends the conversation [at]; nothing happens if it has already ended. */
    fun end(at: Instant) {
        if (!open) return
        status = ConversationStatus.ENDED
        endedAt = at
    }

    fun share(at: Instant) {
        if (sharedAt == null) sharedAt = at
    }

    /** Unsharing cancels a pending review request; a written review stays. */
    fun unshare() {
        sharedAt = null
        if (reviewStatus == ReviewStatus.REQUESTED) cancelReviewRequest()
    }

    fun feedbackGenerated(at: Instant) {
        feedbackAt = at
    }

    /** Shares the conversation and asks for the teacher's review; nothing changes if already requested. */
    fun requestReview(at: Instant) {
        share(at)
        if (reviewStatus == ReviewStatus.NONE) {
            reviewStatus = ReviewStatus.REQUESTED
            reviewRequestedAt = at
        }
    }

    fun cancelReviewRequest() {
        reviewStatus = ReviewStatus.NONE
        reviewRequestedAt = null
    }

    fun reviewed() {
        reviewStatus = ReviewStatus.REVIEWED
    }
}

/** One message of a conversation, by the student or the AI, in order. */
@Entity
@Table(name = "conversation_messages")
class ConversationMessage(
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "conversation_id", nullable = false, updatable = false)
    val conversation: Conversation,

    @Column(nullable = false, updatable = false)
    val position: Int,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10, updatable = false)
    val author: Author,

    @Column(nullable = false, updatable = false, columnDefinition = "text")
    val content: String,

    @Column(nullable = false, updatable = false)
    val createdAt: Instant,

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long? = null,
) : TenantOwnedEntity() {

    /** The message in the translation language, made when the student asks for it. */
    @Column(columnDefinition = "text")
    var translation: String? = null
}
