package br.com.educare.api.conversation

import br.com.educare.api.tenant.TenantOwnedEntity
import br.com.educare.api.user.User
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.FetchType
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.ManyToOne
import jakarta.persistence.SequenceGenerator
import jakarta.persistence.Table
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size
import org.springframework.data.jpa.repository.JpaRepository
import java.time.Instant

enum class TopicSource { PLATFORM, TEACHER }

/**
 * A suggested topic shared by every school. Kept as data, like levels: an operator adds or deactivates rows with
 * SQL; inactive topics are no longer offered. Its id comes from the sequence shared with [ConversationTopic].
 */
@Entity
@Table(name = "platform_conversation_topics")
class PlatformConversationTopic(
    @Column(nullable = false, length = 100)
    val title: String,

    @Column(length = 500)
    val description: String?,

    @Column(nullable = false)
    val position: Int,

    @Column(nullable = false)
    val active: Boolean = true,

    @Id
    val id: Long? = null,
)

interface PlatformConversationTopicRepository : JpaRepository<PlatformConversationTopic, Long> {
    fun findByActiveTrueOrderByPosition(): List<PlatformConversationTopic>
}

/** One of a teacher's own topics, offered only to their students. */
@Entity
@Table(name = "conversation_topics")
class ConversationTopic(
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "teacher_id", nullable = false, updatable = false)
    val teacher: User,

    title: String,

    description: String?,

    @Column(nullable = false, updatable = false)
    val createdAt: Instant = Instant.now(),

    /** Shared with the platform topics, so a `topicId` names exactly one topic. */
    @Id
    @SequenceGenerator(name = "conversation_topic_ids", sequenceName = "conversation_topic_ids", allocationSize = 1)
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "conversation_topic_ids")
    val id: Long? = null,
) : TenantOwnedEntity() {

    @Column(nullable = false, length = 100)
    var title: String = title
        protected set

    @Column(length = 500)
    var description: String? = description
        protected set

    fun change(title: String, description: String?) {
        this.title = title
        this.description = description
    }
}

/** Scoped to the current school by Hibernate (see TenantOwnedEntity). */
interface ConversationTopicRepository : JpaRepository<ConversationTopic, Long> {
    fun findByTeacherId(teacherId: Long): List<ConversationTopic>

    fun countByTeacherId(teacherId: Long): Long

    fun findByTeacherIdAndTitleIgnoreCase(teacherId: Long, title: String): ConversationTopic?
}

data class ConversationTopicRequest(
    @field:NotBlank @field:Size(max = 100)
    val title: String,

    @field:Size(max = 500)
    val description: String? = null,
)

data class ConversationTopicResponse(val id: Long, val title: String, val description: String?, val source: TopicSource)

fun PlatformConversationTopic.toResponse() =
    ConversationTopicResponse(requireNotNull(id), title, description, TopicSource.PLATFORM)

fun ConversationTopic.toResponse() =
    ConversationTopicResponse(requireNotNull(id), title, description, TopicSource.TEACHER)

data class ConversationLanguageResponse(val code: String, val name: String)
