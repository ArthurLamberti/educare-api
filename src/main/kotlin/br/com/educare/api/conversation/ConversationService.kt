package br.com.educare.api.conversation

import br.com.educare.api.auth.CurrentUser
import br.com.educare.api.common.ConflictException
import br.com.educare.api.common.FieldValidationException
import br.com.educare.api.common.LimitReachedException
import br.com.educare.api.common.NotFoundException
import br.com.educare.api.common.TooManyRequestsException
import br.com.educare.api.flashcard.Card
import br.com.educare.api.flashcard.CardBatchResponse
import br.com.educare.api.flashcard.CardRequest
import br.com.educare.api.flashcard.CardSource
import br.com.educare.api.flashcard.FlashcardService
import br.com.educare.api.level.LevelRepository
import br.com.educare.api.student.Student
import br.com.educare.api.student.StudentRepository
import br.com.educare.api.tenant.TenantContext
import br.com.educare.api.tenant.TenantDirectory
import br.com.educare.api.user.Role
import br.com.educare.api.user.UserRepository
import tools.jackson.databind.json.JsonMapper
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
    private val feedbacks: ConversationFeedbackRepository,
    private val reviews: ConversationReviewRepository,
    private val users: UserRepository,
    private val jsonMapper: JsonMapper,
    private val flashcards: FlashcardService,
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

    /**
     * The AI's feedback on the student's ended conversation, generated on the first request and stored: later
     * requests, at the same time included (the conversation is locked), return the stored one.
     */
    @Transactional
    fun feedback(id: Long): FeedbackResponse {
        val conversation = conversations.findByIdForUpdate(id)?.takeIf { isOwn(it) } ?: throw notFound(id)
        if (conversation.open) throw ConflictException("End the conversation before asking for feedback")
        feedbacks.findByIdOrNull(id)?.let { return it.toResponse(conversation) }
        if (conversation.studentMessageCount < properties.feedbackMinStudentMessages) {
            throw ConflictException("Feedback needs at least ${properties.feedbackMinStudentMessages} messages of yours")
        }
        val history = messages.findByConversationIdOrderByPosition(id).map { Turn(it.author, it.content) }
        val result = ai.feedback(
            setupOf(conversation),
            history,
            requireNotNull(properties.languageName(properties.translationLanguage)),
        )
        val now = clock.instant()
        val saved = feedbacks.save(ConversationFeedback(id, jsonMapper.writeValueAsString(result.draft), result.model, now))
        conversation.feedbackGenerated(now)
        return saved.toResponse(conversation)
    }

    /**
     * Turns the feedback's suggested words at [request] positions into the conversation's student's flashcards,
     * marked as AI. Allowed to the student who owns the conversation and to their teacher when it is shared.
     */
    @Transactional
    fun addVocabularyCards(id: Long, request: VocabularyCardsRequest): CardBatchResponse {
        val conversation = conversations.findByIdOrNull(id)?.takeIf { isVisible(it) } ?: throw notFound(id)
        val feedback = feedbacks.findByIdOrNull(id) ?: throw ConflictException("This conversation has no feedback yet")
        val vocabulary = draftOf(feedback).vocabulary
        val positions = requireNotNull(request.items).distinct()
        if (positions.any { it !in vocabulary.indices }) {
            throw FieldValidationException("items", "must be positions from 0 to ${vocabulary.size - 1}")
        }
        // Locked like the teacher's own additions, so the duplicate rule and the card limit hold.
        val student = students.findByIdForUpdate(requireNotNull(conversation.student.id)) ?: throw notFound(id)
        val requests = positions.map { vocabulary[it] }.map { CardRequest(it.term, it.meaning) }
        return flashcards.addFor(student, requests, CardSource.AI)
    }

    /** Shares the student's ended conversation and asks their teacher to review it. */
    @Transactional
    fun requestReview(id: Long): ConversationDetailResponse {
        val conversation = conversations.findByIdForUpdate(id)?.takeIf { isOwn(it) } ?: throw notFound(id)
        if (conversation.open) throw ConflictException("End the conversation before asking for a review")
        if (conversation.reviewStatus == ReviewStatus.REVIEWED) throw ConflictException("This conversation has already been reviewed")
        conversation.requestReview(clock.instant())
        return detailOf(conversation)
    }

    /** Cancels a pending request; the conversation stays shared. */
    @Transactional
    fun cancelReviewRequest(id: Long) {
        val conversation = conversations.findByIdForUpdate(id)?.takeIf { isOwn(it) } ?: throw notFound(id)
        if (conversation.reviewStatus == ReviewStatus.REVIEWED) throw ConflictException("This conversation has already been reviewed")
        conversation.cancelReviewRequest()
    }

    /** The teacher's review of a conversation whose student asked for one; sending it again replaces it. */
    @Transactional
    fun review(id: Long, request: ReviewRequest): ConversationDetailResponse {
        val conversation = conversations.findByIdForUpdate(id)?.takeIf { isVisible(it) } ?: throw notFound(id)
        if (conversation.reviewStatus == ReviewStatus.NONE) throw ConflictException("The student has not asked for a review")
        val comment = request.comment?.trim()?.ifEmpty { null } ?: throw FieldValidationException("comment", "must not be blank")
        val notes = request.aiFeedbackNotes?.trim()?.ifEmpty { null }
        if (conversation.feedbackAt != null) {
            val verdict = request.aiFeedbackVerdict
                ?: throw FieldValidationException("aiFeedbackVerdict", "say whether the AI feedback is correct")
            if (verdict == AiFeedbackVerdict.HAS_ISSUES && notes == null) {
                throw FieldValidationException("aiFeedbackNotes", "say what the AI got wrong")
            }
        } else {
            if (request.aiFeedbackVerdict != null) throw FieldValidationException("aiFeedbackVerdict", "this conversation has no AI feedback")
            if (notes != null) throw FieldValidationException("aiFeedbackNotes", "this conversation has no AI feedback")
        }
        val verdict = request.aiFeedbackVerdict
        val keptNotes = notes.takeIf { verdict == AiFeedbackVerdict.HAS_ISSUES }
        val reviewer = users.getReferenceById(currentUser.id)
        val now = clock.instant()
        val existing = reviews.findByIdOrNull(id)
        if (existing == null) {
            reviews.save(ConversationReview(id, reviewer, comment, verdict, keptNotes, now, now))
        } else {
            existing.reviewer = reviewer
            existing.comment = comment
            existing.aiFeedbackVerdict = verdict
            existing.aiFeedbackNotes = keptNotes
            existing.updatedAt = now
        }
        conversation.reviewed()
        reviews.flush()
        return detailOf(conversation)
    }

    /**
     * Newest first; with [review] = REQUESTED, oldest request first. Students see all theirs; teachers and admins
     * only shared ones.
     */
    fun list(pageable: Pageable, studentId: Long?, review: ReviewStatus? = null): Page<ConversationResponse> {
        val sort = if (review == ReviewStatus.REQUESTED) {
            Sort.by(Sort.Order.asc("reviewRequestedAt"), Sort.Order.asc("id"))
        } else {
            Sort.by(Sort.Order.desc("startedAt"), Sort.Order.desc("id"))
        }
        val sorted = PageRequest.of(pageable.pageNumber, pageable.pageSize, sort)
        val page = when (currentUser.role) {
            Role.STUDENT -> conversations.search(requireNotNull(currentStudent().id), null, null, review, sorted)
            Role.TEACHER -> conversations.search(null, currentUser.id, studentId, review, sorted)
            Role.ADMIN -> conversations.search(null, null, studentId, review, sorted)
        }
        return page.map { it.toResponse(properties) }
    }

    fun get(id: Long): ConversationDetailResponse {
        val conversation = conversations.findByIdOrNull(id)?.takeIf { isVisible(it) } ?: throw notFound(id)
        return detailOf(conversation)
    }

    private fun detailOf(conversation: Conversation): ConversationDetailResponse {
        val id = requireNotNull(conversation.id)
        return ConversationDetailResponse(
            conversation.toResponse(properties),
            messages.findByConversationIdOrderByPosition(id).map { it.toResponse() },
            conversation.feedbackAt?.let { feedbacks.findByIdOrNull(id)?.toResponse(conversation) },
            reviewOf(conversation),
        )
    }

    private fun reviewOf(conversation: Conversation): ReviewResponse? {
        val written = if (conversation.reviewStatus == ReviewStatus.REVIEWED) reviews.findByIdOrNull(requireNotNull(conversation.id)) else null
        if (conversation.reviewStatus == ReviewStatus.NONE) return null
        return ReviewResponse(
            status = conversation.reviewStatus,
            requestedAt = conversation.reviewRequestedAt,
            comment = written?.comment,
            aiFeedbackVerdict = written?.aiFeedbackVerdict,
            aiFeedbackNotes = written?.aiFeedbackNotes,
            reviewerName = written?.reviewer?.name,
            reviewedAt = written?.reviewedAt,
            updatedAt = written?.updatedAt,
        )
    }

    private fun draftOf(feedback: ConversationFeedback): FeedbackDraft = jsonMapper.readValue(feedback.content, FeedbackDraft::class.java)

    /** With each suggested word marked when the conversation's student already has it as a card. */
    private fun ConversationFeedback.toResponse(conversation: Conversation): FeedbackResponse {
        val draft = draftOf(this)
        val owned = flashcards.existingKeys(requireNotNull(conversation.student.id), draft.vocabulary.map { it.term })
        val vocabulary = draft.vocabulary.map { VocabularyItemResponse(it.term, it.meaning, it.example, Card.keyOf(it.term) in owned) }
        return FeedbackResponse(draft.strengths, draft.mistakes, vocabulary, draft.tip, draft.estimatedLevel, "AI", model, createdAt)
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
