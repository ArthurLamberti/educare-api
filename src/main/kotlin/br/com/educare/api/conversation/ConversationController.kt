package br.com.educare.api.conversation

import br.com.educare.api.flashcard.CardBatchResponse
import jakarta.validation.Valid
import org.springframework.data.domain.Page
import org.springframework.data.domain.Pageable
import org.springframework.data.web.PageableDefault
import org.springframework.http.HttpStatus
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/conversations")
class ConversationController(private val service: ConversationService) {

    @PostMapping
    @PreAuthorize("hasRole('STUDENT')")
    @ResponseStatus(HttpStatus.CREATED)
    fun start(@Valid @RequestBody request: StartConversationRequest): ConversationDetailResponse = service.start(request)

    /** Students: all their conversations. Teachers and admins: shared conversations of their students. */
    @GetMapping
    @PreAuthorize("isAuthenticated()")
    fun list(
        @PageableDefault(size = 20) pageable: Pageable,
        @RequestParam(required = false) studentId: Long?,
        @RequestParam(required = false) review: ReviewStatus?,
    ): Page<ConversationResponse> = service.list(pageable, studentId, review)

    @GetMapping("/quota")
    @PreAuthorize("hasRole('STUDENT')")
    fun quota(): ConversationQuotaResponse = service.quota()

    @GetMapping("/{id}")
    @PreAuthorize("isAuthenticated()")
    fun get(@PathVariable id: Long): ConversationDetailResponse = service.get(id)

    @PostMapping("/{id}/messages")
    @PreAuthorize("hasRole('STUDENT')")
    @ResponseStatus(HttpStatus.CREATED)
    fun send(@PathVariable id: Long, @Valid @RequestBody request: SendMessageRequest): SendMessageResponse =
        service.send(id, request)

    /** Anyone but the owning student gets 404. */
    @PostMapping("/{id}/messages/{messageId}/translation")
    @PreAuthorize("isAuthenticated()")
    fun translate(@PathVariable id: Long, @PathVariable messageId: Long): TranslationResponse = service.translate(id, messageId)

    @PostMapping("/{id}/end")
    @PreAuthorize("hasRole('STUDENT')")
    fun end(@PathVariable id: Long): ConversationResponse = service.end(id)

    @PutMapping("/{id}/share")
    @PreAuthorize("hasRole('STUDENT')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun share(@PathVariable id: Long) = service.share(id)

    /** The AI's feedback on an ended conversation: generated once, then returned from storage. */
    @PostMapping("/{id}/feedback")
    @PreAuthorize("hasRole('STUDENT')")
    fun feedback(@PathVariable id: Long): FeedbackResponse = service.feedback(id)

    /** The feedback's suggested words at the given positions become the student's flashcards, marked as AI. */
    @PostMapping("/{id}/feedback/vocabulary/cards")
    @PreAuthorize("hasAnyRole('STUDENT', 'TEACHER')")
    fun addVocabularyCards(@PathVariable id: Long, @Valid @RequestBody request: VocabularyCardsRequest): CardBatchResponse =
        service.addVocabularyCards(id, request)

    /** Shares the conversation and asks the teacher to review it. */
    @PostMapping("/{id}/review-request")
    @PreAuthorize("hasRole('STUDENT')")
    fun requestReview(@PathVariable id: Long): ConversationDetailResponse = service.requestReview(id)

    @DeleteMapping("/{id}/review-request")
    @PreAuthorize("hasRole('STUDENT')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun cancelReviewRequest(@PathVariable id: Long) = service.cancelReviewRequest(id)

    /** The student's teacher writes or replaces their review. */
    @PutMapping("/{id}/review")
    @PreAuthorize("hasRole('TEACHER')")
    fun review(@PathVariable id: Long, @Valid @RequestBody request: ReviewRequest): ConversationDetailResponse =
        service.review(id, request)

    @DeleteMapping("/{id}/share")
    @PreAuthorize("hasRole('STUDENT')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun unshare(@PathVariable id: Long) = service.unshare(id)
}
