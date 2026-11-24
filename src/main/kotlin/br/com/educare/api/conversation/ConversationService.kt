package br.com.educare.api.conversation

import br.com.educare.api.auth.CurrentUser
import br.com.educare.api.common.ConflictException
import br.com.educare.api.common.FieldValidationException
import br.com.educare.api.common.LimitReachedException
import br.com.educare.api.common.NotFoundException
import br.com.educare.api.common.TooManyRequestsException
import br.com.educare.api.level.LevelRepository
import br.com.educare.api.student.Student
import br.com.educare.api.student.StudentRepository
import br.com.educare.api.tenant.TenantContext
import br.com.educare.api.tenant.TenantDirectory
import br.com.educare.api.user.Role
import org.springframework.data.domain.Page
import org.springframework.data.domain.PageRequest
import org.springframework.data.domain.Pageable
import org.springframework.data.domain.Sort
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Conversation practice with the AI. Only the student talks, ends, translates and shares; teachers and admins
 * read shared conversations. Every call to the AI happens inside the transaction, so when it fails nothing of the
 * request is stored and the student can try again.
 */
@Service
@Transactional(readOnly = true)
class ConversationService(
    private val conversations: ConversationRepository,
    private val messages: ConversationMessageRepository,
    private val students: StudentRepository,
    private val levels: LevelRepository,
    private val topics: ConversationTopicService,
    private val tenants: TenantDirectory,
    private val ai: ConversationAi,
    private val currentUser: CurrentUser,
    private val properties: ConversationProperties,
    private val clock: Clock,
) {

    @Transactional
    fun start(request: StartConversationRequest): ConversationDetailResponse {
        val language = request.language?.takeIf { properties.languageName(it) != null }
            ?: throw FieldValidationException("language", "must be one of ${properties.languages.keys.joinToString()}")
        val customTopic = request.customTopic?.trim()?.ifEmpty { null }
        if ((request.topicId == null) == (customTopic == null)) {
            throw FieldValidationException("topic", "choose either a suggested topic or your own")
        }
        val level = request.levelId?.let { id ->
            levels.findByIdOrNull(id)?.takeIf { it.active } ?: throw FieldValidationException("levelId", "Unknown level")
        }
        // Locked, so two starts at the same time cannot both get past the daily limit.
        val student = students.findByUserIdForUpdate(currentUser.id) ?: throw NotFoundException("Student not found")
        val topic = request.topicId?.let { topics.resolve(it, requireNotNull(student.teacher.id)) }

        val now = clock.instant()
        val limit = limitOf(student)
        if (startedToday(student, now) >= limit) {
            throw LimitReachedException(
                "CONVERSATION_LIMIT_REACHED",
                "You have used today's ${if (limit == 1) "conversation" else "$limit conversations"}",
            )
        }

        val conversation = Conversation(
            student = student,
            topicSource = topic?.source?.let { ConversationTopicSource.valueOf(it.name) } ?: ConversationTopicSource.CUSTOM,
            topicId = topic?.id,
            topicTitle = topic?.title ?: requireNotNull(customTopic),
            topicDescription = topic?.description,
            language = language,
            level = level,
            startedAt = now,
        )
        val opening = ai.reply(setupOf(conversation), emptyList())

        // Ended and flushed before the new one is inserted: a student has at most one open conversation.
        conversations.findOpen(requireNotNull(student.id))?.let {
            it.end(now)
            conversations.flush()
        }
        conversations.save(conversation)
        val message = messages.save(ConversationMessage(conversation, conversation.nextPosition(), Author.AI, opening, now))
        conversation.addAiMessage()
        return ConversationDetailResponse(conversation.toResponse(properties), listOf(message.toResponse()))
    }

    /** The 409 for a full conversation keeps the conversation ended, so it must not roll back. */
    @Transactional(noRollbackFor = [ConflictException::class])
    fun send(id: Long, request: SendMessageRequest): SendMessageResponse {
        val conversation = conversations.findByIdForUpdate(id)?.takeIf { isOwn(it) } ?: throw notFound(id)
        if (!conversation.open) throw ConflictException("This conversation has ended")
        val now = clock.instant()
        conversation.lastStudentMessageAt?.let { last ->
            val wait = properties.minMessageInterval - Duration.between(last, now)
            if (wait > Duration.ZERO) throw TooManyRequestsException(maxOf(1, (wait.toMillis() + 999) / 1000))
        }
        // The student's message and the reply.
        if (conversation.messageCount + 2 > properties.maxMessages) {
            conversation.end(now)
            throw ConflictException("This conversation reached ${properties.maxMessages} messages and has ended")
        }

        val history = messages.findByConversationIdOrderByPosition(id).map { Turn(it.author, it.content) } +
            Turn(Author.STUDENT, request.content)
        val reply = ai.reply(setupOf(conversation), history)

        val sent = messages.save(ConversationMessage(conversation, conversation.nextPosition(), Author.STUDENT, request.content, now))
        conversation.addStudentMessage(now, properties.maxGap, properties.minimumDuration, properties.minimumMessages)
        val answer = messages.save(ConversationMessage(conversation, conversation.nextPosition(), Author.AI, reply, clock.instant()))
        conversation.addAiMessage()
        return SendMessageResponse(sent.toResponse(), answer.toResponse(), conversation.toResponse(properties))
    }

    /** Stored with the message, so asking again does not call the AI. Counts for nothing in the conversation. */
    @Transactional
    fun translate(id: Long, messageId: Long): TranslationResponse {
        val conversation = conversations.findByIdOrNull(id)?.takeIf { isOwn(it) } ?: throw notFound(id)
        val message = messages.findForUpdate(id, messageId) ?: throw NotFoundException("Message $messageId not found")
        if (message.author != Author.AI) throw ConflictException("Only the AI's messages can be translated")
        if (conversation.language == properties.translationLanguage) {
            throw ConflictException("This conversation is already in the translation language")
        }
        val translation = message.translation
            ?: ai.translate(message.content, requireNotNull(properties.languageName(properties.translationLanguage)))
                .also { message.translation = it }
        return TranslationResponse(messageId, translation)
    }

    @Transactional
    fun end(id: Long): ConversationResponse {
        val conversation = conversations.findByIdForUpdate(id)?.takeIf { isOwn(it) } ?: throw notFound(id)
        conversation.end(clock.instant())
        return conversation.toResponse(properties)
    }

    /** Ends the current school's open conversations idle for longer than the timeout, at their last activity. */
    @Transactional
    fun endIdle(): Int {
        val idle = conversations.findIdle(clock.instant() - properties.idleTimeout)
        idle.forEach { it.end(it.lastActivityAt) }
        return idle.size
    }

    @Transactional
    fun share(id: Long) {
        val conversation = conversations.findByIdForUpdate(id)?.takeIf { isOwn(it) } ?: throw notFound(id)
        if (conversation.open) throw ConflictException("End the conversation before sharing it")
        conversation.share(clock.instant())
    }

    @Transactional
    fun unshare(id: Long) {
        val conversation = conversations.findByIdForUpdate(id)?.takeIf { isOwn(it) } ?: throw notFound(id)
        conversation.unshare()
    }

    /** Newest first. Students see all theirs; teachers and admins only shared ones. */
    fun list(pageable: Pageable, studentId: Long?): Page<ConversationResponse> {
        val sorted = PageRequest.of(pageable.pageNumber, pageable.pageSize, Sort.by(Sort.Order.desc("startedAt"), Sort.Order.desc("id")))
        val page = when (currentUser.role) {
            Role.STUDENT -> conversations.search(requireNotNull(currentStudent().id), null, null, sorted)
            Role.TEACHER -> conversations.search(null, currentUser.id, studentId, sorted)
            Role.ADMIN -> conversations.search(null, null, studentId, sorted)
        }
        return page.map { it.toResponse(properties) }
    }

    fun get(id: Long): ConversationDetailResponse {
        val conversation = conversations.findByIdOrNull(id)?.takeIf { isVisible(it) } ?: throw notFound(id)
        return ConversationDetailResponse(
            conversation.toResponse(properties),
            messages.findByConversationIdOrderByPosition(id).map { it.toResponse() },
        )
    }

    fun quota(): ConversationQuotaResponse {
        val student = currentStudent()
        val limit = limitOf(student)
        val used = startedToday(student, clock.instant()).toInt()
        return ConversationQuotaResponse(limit, used, maxOf(0, limit - used))
    }

    private fun setupOf(conversation: Conversation) = ConversationSetup(
        topic = conversation.topicTitle,
        topicDescription = conversation.topicDescription,
        level = conversation.level?.code,
        studentFirstName = conversation.student.user.name.trim().substringBefore(' '),
        language = requireNotNull(properties.languageName(conversation.language)) { "Unsupported language ${conversation.language}" },
        nativeLanguage = requireNotNull(properties.languageName(properties.translationLanguage)),
    )

    private fun limitOf(student: Student): Int = student.conversationsPerDay ?: properties.defaultConversationsPerDay

    /** Conversations [student] started on the school's current day. */
    private fun startedToday(student: Student, now: Instant): Long {
        val zone = zone()
        val today = LocalDate.ofInstant(now, zone)
        return conversations.countStarted(
            requireNotNull(student.id),
            today.atStartOfDay(zone).toInstant(),
            today.plusDays(1).atStartOfDay(zone).toInstant(),
        )
    }

    private fun zone(): ZoneId {
        val tenant = tenants.findById(requireNotNull(TenantContext.get())) ?: error("Unknown school")
        return ZoneId.of(tenant.timeZone)
    }

    private fun currentStudent(): Student = students.findByUserId(currentUser.id) ?: throw NotFoundException("Student not found")

    private fun isOwn(conversation: Conversation) =
        currentUser.role == Role.STUDENT && conversation.student.user.id == currentUser.id

    private fun isVisible(conversation: Conversation) = when (currentUser.role) {
        Role.STUDENT -> conversation.student.user.id == currentUser.id
        Role.TEACHER -> conversation.sharedAt != null && conversation.student.teacher.id == currentUser.id
        Role.ADMIN -> conversation.sharedAt != null
    }

    private fun notFound(id: Long) = NotFoundException("Conversation $id not found")
}
