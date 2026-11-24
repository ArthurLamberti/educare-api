package br.com.educare.api.conversation

import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/conversation-topics")
class ConversationTopicController(private val service: ConversationTopicService) {

    @GetMapping
    @PreAuthorize("hasAnyRole('STUDENT', 'TEACHER')")
    fun list(): List<ConversationTopicResponse> = service.list()

    @PostMapping
    @PreAuthorize("hasRole('TEACHER')")
    @ResponseStatus(HttpStatus.CREATED)
    fun create(@Valid @RequestBody request: ConversationTopicRequest): ConversationTopicResponse = service.create(request)

    @PutMapping("/{id}")
    @PreAuthorize("hasRole('TEACHER')")
    fun update(@PathVariable id: Long, @Valid @RequestBody request: ConversationTopicRequest): ConversationTopicResponse =
        service.update(id, request)

    @DeleteMapping("/{id}")
    @PreAuthorize("hasRole('TEACHER')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun delete(@PathVariable id: Long) = service.delete(id)
}

@RestController
class ConversationLanguageController(private val properties: ConversationProperties) {

    /** The languages a student can choose for a conversation, for any signed-in user. */
    @GetMapping("/api/conversation-languages")
    @PreAuthorize("isAuthenticated()")
    fun list(): List<ConversationLanguageResponse> =
        properties.languages.map { (code, name) -> ConversationLanguageResponse(code, name) }
}
