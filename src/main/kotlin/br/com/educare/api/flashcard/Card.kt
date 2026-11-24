package br.com.educare.api.flashcard

import br.com.educare.api.review.ReviewState
import br.com.educare.api.review.Scheduled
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
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.Locale

/** Who wrote a card: the teacher, or an AI (vocabulary suggested in a conversation feedback). */
enum class CardSource { TEACHER, AI }

/**
 * One flashcard of one student, with that student's spaced-repetition state. Edits keep the id and the
 * state, so fixing a typo does not reset progress. A card never rated has no [dueAt] (it is new).
 */
@Entity
@Table(name = "cards")
class Card(
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "student_id", nullable = false, updatable = false)
    val student: Student,

    front: String,
    back: String,

    @Column(nullable = false, updatable = false)
    val createdAt: Instant,

    /** Fixed at creation: editing an AI card keeps it marked as AI. */
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10, updatable = false)
    val source: CardSource = CardSource.TEACHER,

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long? = null,
) : TenantOwnedEntity() {

    @Column(nullable = false, length = 1000)
    var front: String = front
        protected set

    @Column(nullable = false, length = 1000)
    var back: String = back
        protected set

    /** [front] normalized by [keyOf]: unique per student, so a word is never on two cards. */
    @Column(nullable = false, length = 1000)
    var frontKey: String = keyOf(front)
        protected set

    @Column(nullable = false)
    var updatedAt: Instant = createdAt
        protected set

    @Column(nullable = false, precision = 4, scale = 2)
    var ease: BigDecimal = ReviewState.NEW.ease
        protected set

    @Column(nullable = false)
    var intervalDays: Int = 0
        protected set

    @Column(nullable = false)
    var repetitions: Int = 0
        protected set

    var dueAt: Instant? = null
        protected set

    var lastReviewedAt: Instant? = null
        protected set

    var introducedOn: LocalDate? = null
        protected set

    val isNew: Boolean get() = dueAt == null

    val state: ReviewState get() = ReviewState(ease, intervalDays, repetitions)

    fun edit(front: String, back: String, at: Instant) {
        this.front = front
        this.back = back
        frontKey = keyOf(front)
        updatedAt = at
    }

    /** Applies a rating made at [at]; [today] is the school day, recorded on the first rating. */
    fun review(scheduled: Scheduled, at: Instant, today: LocalDate) {
        if (introducedOn == null) introducedOn = today
        ease = scheduled.state.ease
        intervalDays = scheduled.state.intervalDays
        repetitions = scheduled.state.repetitions
        dueAt = scheduled.dueAt
        lastReviewedAt = at
    }

    companion object {
        private val WHITESPACE = Regex("\\s+")

        /**
         * The duplicate key of a front: trimmed, inner whitespace collapsed, lowercased; accents count.
         * Migration V18 computes the same key in SQL.
         */
        fun keyOf(front: String): String = front.trim().replace(WHITESPACE, " ").lowercase(Locale.ROOT)
    }
}
