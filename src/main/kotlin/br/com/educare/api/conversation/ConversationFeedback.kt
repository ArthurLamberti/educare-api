package br.com.educare.api.conversation

import br.com.educare.api.tenant.TenantOwnedEntity
import br.com.educare.api.user.User
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.FetchType
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.ManyToOne
import jakarta.persistence.Table
import org.springframework.data.jpa.repository.JpaRepository
import java.time.Instant

/** The AI's feedback on a conversation, generated once. [content] is a [FeedbackDraft] as JSON. */
@Entity
@Table(name = "conversation_feedback")
class ConversationFeedback(
    @Id
    @Column(name = "conversation_id")
    val conversationId: Long,

    @Column(nullable = false, updatable = false, columnDefinition = "text")
    val content: String,

    @Column(nullable = false, length = 100, updatable = false)
    val model: String,

    @Column(nullable = false, updatable = false)
    val createdAt: Instant,
) : TenantOwnedEntity()

enum class AiFeedbackVerdict { CORRECT, HAS_ISSUES }

/** The teacher's review of a conversation, written after the student asked for it. */
@Entity
@Table(name = "conversation_reviews")
class ConversationReview(
    @Id
    @Column(name = "conversation_id")
    val conversationId: Long,

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "reviewer_id", nullable = false)
    var reviewer: User,

    @Column(nullable = false, length = 4000)
    var comment: String,

    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    var aiFeedbackVerdict: AiFeedbackVerdict?,

    @Column(length = 2000)
    var aiFeedbackNotes: String?,

    @Column(nullable = false, updatable = false)
    val reviewedAt: Instant,

    @Column(nullable = false)
    var updatedAt: Instant,
) : TenantOwnedEntity()

/** Scoped to the current school by Hibernate (see TenantOwnedEntity). */
interface ConversationFeedbackRepository : JpaRepository<ConversationFeedback, Long>

/** Scoped to the current school by Hibernate (see TenantOwnedEntity). */
interface ConversationReviewRepository : JpaRepository<ConversationReview, Long>
