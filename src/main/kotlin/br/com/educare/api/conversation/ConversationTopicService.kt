package br.com.educare.api.conversation

import br.com.educare.api.auth.CurrentUser
import br.com.educare.api.common.ConflictException
import br.com.educare.api.common.FieldValidationException
import br.com.educare.api.common.NotFoundException
import br.com.educare.api.student.StudentRepository
import br.com.educare.api.user.Role
import br.com.educare.api.user.UserRepository
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/** A topic chosen to start a conversation, whichever table it came from. */
data class ChosenTopic(val id: Long, val title: String, val description: String?, val source: TopicSource)

/**
 * Suggested topics: the platform's, plus each teacher's own. A student sees their teacher's; a teacher manages
 * theirs. Other teachers' topics and platform topics are reported as 404 when edited.
 */
@Service
@Transactional(readOnly = true)
class ConversationTopicService(
    private val platformTopics: PlatformConversationTopicRepository,
    private val topics: ConversationTopicRepository,
    private val students: StudentRepository,
    private val users: UserRepository,
    private val currentUser: CurrentUser,
    private val properties: ConversationProperties,
    private val clock: Clock,
) {

    /** Platform topics first (in their order), then the teacher's by title. */
    fun list(): List<ConversationTopicResponse> {
        val teacherId = when (currentUser.role) {
            Role.STUDENT -> requireNotNull(currentStudentTeacherId())
            else -> currentUser.id
        }
        return platformTopics.findByActiveTrueOrderByPosition().map { it.toResponse() } +
            topics.findByTeacherId(teacherId).sortedBy { it.title.lowercase() }.map { it.toResponse() }
    }

    @Transactional
    fun create(request: ConversationTopicRequest): ConversationTopicResponse {
        val title = request.title.trim()
        if (topics.countByTeacherId(currentUser.id) >= properties.maxTopicsPerTeacher) {
            throw ConflictException("A teacher can have at most ${properties.maxTopicsPerTeacher} topics")
        }
        requireFreeTitle(title, except = null)
        val teacher = users.findByIdOrNull(currentUser.id) ?: throw NotFoundException("User not found")
        return topics.saveAndFlush(ConversationTopic(teacher, title, request.description.clean(), clock.instant())).toResponse()
    }

    @Transactional
    fun update(id: Long, request: ConversationTopicRequest): ConversationTopicResponse {
        val topic = findOwn(id)
        val title = request.title.trim()
        requireFreeTitle(title, except = topic)
        topic.change(title, request.description.clean())
        topics.flush()
        return topic.toResponse()
    }

    /** Conversations keep their own copy of the topic, so they do not change. */
    @Transactional
    fun delete(id: Long) {
        topics.delete(findOwn(id))
    }

    /** For a new conversation: an active platform topic or one of [teacherId]'s, else 400 on `topicId`. */
    fun resolve(topicId: Long, teacherId: Long): ChosenTopic {
        platformTopics.findByIdOrNull(topicId)?.takeIf { it.active }?.let {
            return ChosenTopic(requireNotNull(it.id), it.title, it.description, TopicSource.PLATFORM)
        }
        topics.findByIdOrNull(topicId)?.takeIf { it.teacher.id == teacherId }?.let {
            return ChosenTopic(requireNotNull(it.id), it.title, it.description, TopicSource.TEACHER)
        }
        throw FieldValidationException("topicId", "Unknown topic")
    }

    private fun currentStudentTeacherId(): Long? = students.findByUserId(currentUser.id)?.teacher?.id

    private fun findOwn(id: Long): ConversationTopic =
        topics.findByIdOrNull(id)?.takeIf { it.teacher.id == currentUser.id }
            ?: throw NotFoundException("Topic $id not found")

    private fun requireFreeTitle(title: String, except: ConversationTopic?) {
        val same = topics.findByTeacherIdAndTitleIgnoreCase(currentUser.id, title)
        if (same != null && same.id != except?.id) throw ConflictException("You already have a topic named \"$title\"")
    }

    private fun String?.clean(): String? = this?.trim()?.ifEmpty { null }
}
