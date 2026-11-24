package br.com.educare.api.conversation

import jakarta.persistence.LockModeType
import org.springframework.data.domain.Page
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import java.time.Instant

/** Scoped to the current school by Hibernate (see TenantOwnedEntity). */
interface ConversationRepository : JpaRepository<Conversation, Long> {

    /** Locks the conversation so its messages are added one turn at a time. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from Conversation c where c.id = :id")
    fun findByIdForUpdate(id: Long): Conversation?

    @Query("select c from Conversation c where c.student.id = :studentId and c.status = br.com.educare.api.conversation.ConversationStatus.OPEN")
    fun findOpen(studentId: Long): Conversation?

    @Query("select count(c) from Conversation c where c.student.id = :studentId and c.startedAt >= :from and c.startedAt < :to")
    fun countStarted(studentId: Long, from: Instant, to: Instant): Long

    /** Open conversations whose student has done nothing since [before]. */
    @Query(
        """
        select c from Conversation c
        where c.status = br.com.educare.api.conversation.ConversationStatus.OPEN
          and coalesce(c.lastStudentMessageAt, c.startedAt) < :before
        """,
    )
    fun findIdle(before: Instant): List<Conversation>

    /**
     * Conversations visible to a role: a student's own ([ownStudentId]); the shared conversations of a teacher's
     * students ([teacherId]); or every shared conversation of the school (both null, for admins).
     */
    @Query(
        value = """
            select c from Conversation c join fetch c.student s join fetch s.user
            where (:ownStudentId is null or s.id = :ownStudentId)
              and (:ownStudentId is not null or c.sharedAt is not null)
              and (:teacherId is null or s.teacher.id = :teacherId)
              and (:studentId is null or s.id = :studentId)
              and (:review is null or c.reviewStatus = :review)
        """,
        countQuery = """
            select count(c) from Conversation c join c.student s
            where (:ownStudentId is null or s.id = :ownStudentId)
              and (:ownStudentId is not null or c.sharedAt is not null)
              and (:teacherId is null or s.teacher.id = :teacherId)
              and (:studentId is null or s.id = :studentId)
              and (:review is null or c.reviewStatus = :review)
        """,
    )
    fun search(ownStudentId: Long?, teacherId: Long?, studentId: Long?, review: ReviewStatus?, pageable: Pageable): Page<Conversation>
}

/** Scoped to the current school by Hibernate (see TenantOwnedEntity). */
interface ConversationMessageRepository : JpaRepository<ConversationMessage, Long> {

    fun findByConversationIdOrderByPosition(conversationId: Long): List<ConversationMessage>

    /** Locks the message so it is translated only once. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select m from ConversationMessage m where m.id = :id and m.conversation.id = :conversationId")
    fun findForUpdate(conversationId: Long, id: Long): ConversationMessage?
}
