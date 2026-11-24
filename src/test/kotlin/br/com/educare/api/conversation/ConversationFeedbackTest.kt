package br.com.educare.api.conversation

import br.com.educare.api.support.IntegrationTest
import br.com.educare.api.support.auth
import br.com.educare.api.support.json
import org.hamcrest.Matchers.contains
import org.hamcrest.Matchers.hasSize
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import java.time.Instant
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.test.assertEquals

/** Change 20: AI feedback on ended conversations and the teacher's review (the AI is FakeConversationAi). */
class ConversationFeedbackTest : IntegrationTest() {

    lateinit var ana: String
    lateinit var bob: String
    lateinit var admin: String
    lateinit var maria: String
    lateinit var joao: String
    lateinit var pedro: String

    private val t0 = Instant.parse("2026-11-24T13:00:00Z")
    private var seconds = 0L

    @BeforeEach
    fun school() {
        provisionSchool("alpha")
        createTeacher("alpha", "ana@alpha.com")
        createTeacher("alpha", "bob@alpha.com")
        ana = tokenFor("alpha", "ana@alpha.com")
        bob = tokenFor("alpha", "bob@alpha.com")
        admin = tokenFor("alpha")
        createStudent("alpha", ana, "maria@alpha.com", name = "Maria Silva")
        createStudent("alpha", ana, "joao@alpha.com", name = "João")
        createStudent("alpha", bob, "pedro@alpha.com", name = "Pedro")
        maria = tokenFor("alpha", "maria@alpha.com")
        joao = tokenFor("alpha", "joao@alpha.com")
        pedro = tokenFor("alpha", "pedro@alpha.com")
        clock.now = t0
        jdbc.update("UPDATE students SET conversations_per_day = 50")
    }

    private fun tick() {
        seconds += 10
        clock.now = t0.plusSeconds(seconds)
    }

    private fun travelling() =
        jdbc.queryForObject("SELECT id FROM platform_conversation_topics WHERE title = 'Travelling'", Long::class.java)

    /** A conversation of [token] with [studentMessages] messages of theirs, ended unless [ended] is false. */
    private fun conversation(token: String = maria, studentMessages: Int = 3, ended: Boolean = true): Long {
        tick()
        val response = mockMvc.post("/api/conversations") {
            auth("alpha", token)
            json("""{"language":"en","topicId":${travelling()}}""")
        }.andReturn().response
        assertEquals(201, response.status, response.contentAsString)
        val id = jsonMapper.readTree(response.contentAsString).get("conversation").get("id").asLong()
        repeat(studentMessages) {
            tick()
            mockMvc.post("/api/conversations/$id/messages") {
                auth("alpha", token)
                json("""{"content":"I go to Lima last year"}""")
            }.andExpect { status { isCreated() } }
        }
        if (ended) mockMvc.post("/api/conversations/$id/end") { auth("alpha", token) }.andExpect { status { isOk() } }
        return id
    }

    private fun feedback(id: Long, token: String = maria) = mockMvc.post("/api/conversations/$id/feedback") { auth("alpha", token) }

    private fun get(id: Long, token: String = maria) = mockMvc.get("/api/conversations/$id") { auth("alpha", token) }

    private fun requestReview(id: Long, token: String = maria) = mockMvc.post("/api/conversations/$id/review-request") { auth("alpha", token) }

    private fun cancelReview(id: Long, token: String = maria) = mockMvc.delete("/api/conversations/$id/review-request") { auth("alpha", token) }

    private fun review(id: Long, body: String, token: String = ana) = mockMvc.put("/api/conversations/$id/review") {
        auth("alpha", token)
        json(body)
    }

    private fun feedbackRows() = jdbc.queryForObject("SELECT count(*) FROM conversation_feedback", Long::class.java)

    @Nested
    inner class AiFeedback {

        @Test
        fun `a student gets feedback on an ended conversation`() {
            val id = conversation()
            feedback(id).andExpect {
                status { isOk() }
                jsonPath("$.strengths", contains("Você fez perguntas ao seu parceiro."))
                jsonPath("$.mistakes[0].original") { value("I go to Lima last year") }
                jsonPath("$.mistakes[0].correction") { value("I went to Lima last year") }
                jsonPath("$.mistakes[0].explanation") { value("Use o passado simples.") }
                jsonPath("$.vocabulary[0].term") { value("sightseeing") }
                jsonPath("$.tip") { value("Tente usar mais conectivos.") }
                jsonPath("$.estimatedLevel") { value("A2") }
                jsonPath("$.generatedBy") { value("AI") }
                jsonPath("$.model") { value("fake-model") }
            }
            val call = conversationAi.feedbacks.single()
            assertEquals("Brazilian Portuguese", call.targetLanguage)
            assertEquals("English", call.setup.language)
            assertEquals(7, call.history.size)
            assertEquals(Author.AI, call.history.first().author)
        }

        @Test
        fun `it is generated once and then read from storage`() {
            val id = conversation()
            feedback(id).andExpect { status { isOk() } }
            feedback(id).andExpect {
                status { isOk() }
                jsonPath("$.tip") { value("Tente usar mais conectivos.") }
            }
            assertEquals(1, conversationAi.feedbacks.size)
            get(id).andExpect {
                jsonPath("$.feedback.generatedBy") { value("AI") }
                jsonPath("$.feedback.estimatedLevel") { value("A2") }
                jsonPath("$.conversation.hasFeedback") { value(true) }
            }
            assertEquals(1, conversationAi.feedbacks.size)
        }

        @Test
        fun `two requests at the same time make one feedback`() {
            val id = conversation()
            val pool = Executors.newFixedThreadPool(2)
            try {
                val results = pool.invokeAll(List(2) { Callable { feedback(id).andReturn().response.status } }).map { it.get() }
                assertEquals(listOf(200, 200), results)
            } finally {
                pool.shutdown()
            }
            assertEquals(1, conversationAi.feedbacks.size)
            assertEquals(1, feedbackRows())
        }

        @Test
        fun `when the AI fails nothing is stored and a later request works`() {
            val id = conversation()
            conversationAi.failing = true
            feedback(id).andExpect { status { isServiceUnavailable() } }
            assertEquals(0, feedbackRows())
            get(id).andExpect {
                jsonPath("$.feedback") { doesNotExist() }
                jsonPath("$.conversation.hasFeedback") { value(false) }
            }
            conversationAi.failing = false
            feedback(id).andExpect { status { isOk() } }
        }

        @Test
        fun `an open or too short conversation gets no feedback`() {
            val open = conversation(ended = false)
            feedback(open).andExpect { status { isConflict() } }
            val short = conversation(studentMessages = 2)
            feedback(short).andExpect { status { isConflict() } }
            get(short).andExpect { jsonPath("$.conversation.minimumFeedbackMessages") { value(3) } }
            assertEquals(0, conversationAi.feedbacks.size)
        }

        @Test
        fun `only the owning student asks for it`() {
            val id = conversation()
            feedback(id, joao).andExpect { status { isNotFound() } }
            feedback(id, ana).andExpect { status { isForbidden() } }
            feedback(id, admin).andExpect { status { isForbidden() } }
        }

        @Test
        fun `the teacher reads the feedback of a shared conversation`() {
            val id = conversation()
            feedback(id).andExpect { status { isOk() } }
            mockMvc.put("/api/conversations/$id/share") { auth("alpha", maria) }.andExpect { status { isNoContent() } }
            get(id, ana).andExpect {
                status { isOk() }
                jsonPath("$.feedback.tip") { value("Tente usar mais conectivos.") }
                jsonPath("$.review") { doesNotExist() }
                jsonPath("$.conversation.reviewStatus") { value("NONE") }
            }
        }
    }

    @Nested
    inner class VocabularyCards {

        private fun addCards(id: Long, items: String, token: String = maria) =
            mockMvc.post("/api/conversations/$id/feedback/vocabulary/cards") {
                auth("alpha", token)
                json("""{"items":$items}""")
            }

        private fun mariaId() = jdbc.queryForObject("SELECT s.id FROM students s JOIN users u ON u.id = s.user_id WHERE u.email = 'maria@alpha.com'", Long::class.java)

        private fun withFeedback(): Long = conversation().also { feedback(it).andExpect { status { isOk() } } }

        @Test
        fun `the student adds suggested words as AI cards`() {
            val id = withFeedback()
            addCards(id, "[0, 2, 0]").andExpect {
                status { isOk() }
                jsonPath("$.added", hasSize<Any>(2))
                jsonPath("$.added[0].front") { value("sightseeing") }
                jsonPath("$.added[0].back") { value("passear e conhecer pontos turísticos") }
                jsonPath("$.added[0].source") { value("AI") }
                jsonPath("$.added[1].front") { value("favorite") }
                jsonPath("$.skipped", hasSize<Any>(0))
            }
            get(id).andExpect {
                jsonPath("$.feedback.vocabulary[0].inFlashcards") { value(true) }
                jsonPath("$.feedback.vocabulary[1].inFlashcards") { value(false) }
                jsonPath("$.feedback.vocabulary[2].inFlashcards") { value(true) }
            }
            mockMvc.get("/api/cards") { auth("alpha", maria) }.andExpect {
                jsonPath("$[0].source") { value("AI") }
            }
            mockMvc.get("/api/reviews/queue") { auth("alpha", maria) }.andExpect {
                jsonPath("$.cards[0].source") { value("AI") }
            }
        }

        @Test
        fun `words the student already has are skipped, with no error`() {
            mockMvc.post("/api/students/${mariaId()}/cards") {
                auth("alpha", ana)
                json("""{"front":" Trip ","back":"viagem"}""")
            }.andExpect { status { isCreated() } }
            val id = withFeedback()
            get(id).andExpect { jsonPath("$.feedback.vocabulary[1].inFlashcards") { value(true) } }
            addCards(id, "[1]").andExpect {
                status { isOk() }
                jsonPath("$.added", hasSize<Any>(0))
                jsonPath("$.skipped", contains("trip"))
            }
        }

        @Test
        fun `the teacher adds on a shared conversation, and editing keeps the AI source`() {
            val id = withFeedback()
            addCards(id, "[1]", ana).andExpect { status { isNotFound() } }
            mockMvc.put("/api/conversations/$id/share") { auth("alpha", maria) }
            val body = addCards(id, "[1]", ana).andExpect {
                status { isOk() }
                jsonPath("$.added[0].source") { value("AI") }
                jsonPath("$.added[0].studentId") { value(mariaId()) }
            }.andReturn().response.contentAsString
            val cardId = jsonMapper.readTree(body).get("added").get(0).get("id").asLong()
            mockMvc.put("/api/cards/$cardId") {
                auth("alpha", ana)
                json("""{"front":"trip","back":"viagem curta"}""")
            }.andExpect {
                status { isOk() }
                jsonPath("$.back") { value("viagem curta") }
                jsonPath("$.source") { value("AI") }
            }
            addCards(id, "[0]", bob).andExpect { status { isNotFound() } }
            addCards(id, "[0]", admin).andExpect { status { isForbidden() } }
        }

        @Test
        fun `positions must exist and the feedback must too`() {
            val noFeedback = conversation()
            addCards(noFeedback, "[0]").andExpect { status { isConflict() } }
            val id = withFeedback()
            addCards(id, "[3]").andExpect {
                status { isBadRequest() }
                jsonPath("$.errors.items") { exists() }
            }
            addCards(id, "[]").andExpect { status { isBadRequest() } }
            addCards(id, "[0]", joao).andExpect { status { isNotFound() } }
        }

        @Test
        fun `the card limit still applies`() {
            val id = withFeedback()
            val student = mariaId()
            jdbc.update(
                """INSERT INTO cards (tenant_id, student_id, front, back, front_key, created_at, updated_at, ease, interval_days, repetitions)
                   SELECT s.tenant_id, s.id, 'w' || g, 'b', 'w' || g, now(), now(), 2.5, 0, 0
                   FROM students s, generate_series(1, 2000) g WHERE s.id = ?""",
                student,
            )
            addCards(id, "[0]").andExpect { status { isConflict() } }
        }
    }

    @Nested
    inner class ReviewRequests {

        @Test
        fun `asking for a review shares the conversation`() {
            val id = conversation()
            requestReview(id).andExpect {
                status { isOk() }
                jsonPath("$.conversation.shared") { value(true) }
                jsonPath("$.conversation.reviewStatus") { value("REQUESTED") }
                jsonPath("$.review.status") { value("REQUESTED") }
                jsonPath("$.review.requestedAt") { exists() }
                jsonPath("$.review.comment") { doesNotExist() }
            }
            requestReview(id).andExpect { status { isOk() } }
            get(id, ana).andExpect { jsonPath("$.conversation.reviewStatus") { value("REQUESTED") } }
        }

        @Test
        fun `an open conversation cannot be reviewed`() {
            requestReview(conversation(ended = false)).andExpect { status { isConflict() } }
        }

        @Test
        fun `cancelling keeps the conversation shared`() {
            val id = conversation()
            requestReview(id)
            cancelReview(id).andExpect { status { isNoContent() } }
            get(id).andExpect {
                jsonPath("$.conversation.reviewStatus") { value("NONE") }
                jsonPath("$.conversation.shared") { value(true) }
                jsonPath("$.review") { doesNotExist() }
            }
        }

        @Test
        fun `only students ask, and only for their own conversations`() {
            val id = conversation()
            requestReview(id, ana).andExpect { status { isForbidden() } }
            requestReview(id, joao).andExpect { status { isNotFound() } }
        }

        @Test
        fun `unsharing cancels a pending request`() {
            val id = conversation()
            requestReview(id)
            mockMvc.delete("/api/conversations/$id/share") { auth("alpha", maria) }.andExpect { status { isNoContent() } }
            get(id).andExpect { jsonPath("$.conversation.reviewStatus") { value("NONE") } }
            mockMvc.get("/api/conversations?review=REQUESTED") { auth("alpha", ana) }.andExpect { jsonPath("$.totalElements") { value(0) } }
        }

        @Test
        fun `unsharing keeps a written review`() {
            val id = conversation()
            requestReview(id)
            review(id, """{"comment":"Muito bem!"}""").andExpect { status { isOk() } }
            mockMvc.delete("/api/conversations/$id/share") { auth("alpha", maria) }
            review(id, """{"comment":"Outra"}""").andExpect { status { isNotFound() } }
            mockMvc.put("/api/conversations/$id/share") { auth("alpha", maria) }
            get(id, ana).andExpect {
                jsonPath("$.conversation.reviewStatus") { value("REVIEWED") }
                jsonPath("$.review.comment") { value("Muito bem!") }
            }
            requestReview(id).andExpect { status { isConflict() } }
            cancelReview(id).andExpect { status { isConflict() } }
        }
    }

    @Nested
    inner class TeacherReview {

        @Test
        fun `the teacher reviews the AI feedback and comments`() {
            val id = conversation()
            feedback(id)
            requestReview(id)
            review(id, """{"comment":" Bom trabalho! ","aiFeedbackVerdict":"HAS_ISSUES","aiFeedbackNotes":"O nível é B1."}""").andExpect {
                status { isOk() }
                jsonPath("$.review.status") { value("REVIEWED") }
                jsonPath("$.review.comment") { value("Bom trabalho!") }
                jsonPath("$.review.aiFeedbackVerdict") { value("HAS_ISSUES") }
                jsonPath("$.review.aiFeedbackNotes") { value("O nível é B1.") }
                jsonPath("$.review.reviewerName") { exists() }
                jsonPath("$.review.reviewedAt") { exists() }
            }
            get(id).andExpect {
                jsonPath("$.conversation.reviewStatus") { value("REVIEWED") }
                jsonPath("$.review.comment") { value("Bom trabalho!") }
                jsonPath("$.feedback.tip") { exists() }
            }
        }

        @Test
        fun `with AI feedback the verdict is required, and issues need notes`() {
            val id = conversation()
            feedback(id)
            requestReview(id)
            review(id, """{"comment":"Ok"}""").andExpect {
                status { isBadRequest() }
                jsonPath("$.errors.aiFeedbackVerdict") { exists() }
            }
            review(id, """{"comment":"Ok","aiFeedbackVerdict":"HAS_ISSUES"}""").andExpect {
                status { isBadRequest() }
                jsonPath("$.errors.aiFeedbackNotes") { exists() }
            }
            review(id, """{"comment":"  "}""").andExpect {
                status { isBadRequest() }
                jsonPath("$.errors.comment") { exists() }
            }
            review(id, """{"comment":"Ok","aiFeedbackVerdict":"CORRECT","aiFeedbackNotes":"ignored"}""").andExpect {
                status { isOk() }
                jsonPath("$.review.aiFeedbackNotes") { doesNotExist() }
            }
        }

        @Test
        fun `without AI feedback there is no verdict`() {
            val id = conversation()
            requestReview(id)
            review(id, """{"comment":"Ok","aiFeedbackVerdict":"CORRECT"}""").andExpect {
                status { isBadRequest() }
                jsonPath("$.errors.aiFeedbackVerdict") { exists() }
            }
            review(id, """{"comment":"Ok"}""").andExpect {
                status { isOk() }
                jsonPath("$.review.aiFeedbackVerdict") { doesNotExist() }
            }
        }

        @Test
        fun `the teacher edits the review`() {
            val id = conversation()
            requestReview(id)
            review(id, """{"comment":"Primeira"}""")
            tick()
            review(id, """{"comment":"Segunda"}""").andExpect {
                status { isOk() }
                jsonPath("$.review.comment") { value("Segunda") }
            }
            val (reviewed, updated) = jdbc.queryForMap("SELECT reviewed_at, updated_at FROM conversation_reviews").let {
                it["reviewed_at"].toString() to it["updated_at"].toString()
            }
            assert(reviewed != updated)
        }

        @Test
        fun `a review needs a request, the right teacher and the teacher role`() {
            val shared = conversation()
            mockMvc.put("/api/conversations/$shared/share") { auth("alpha", maria) }
            review(shared, """{"comment":"Ok"}""").andExpect { status { isConflict() } }

            val id = conversation()
            requestReview(id)
            review(id, """{"comment":"Ok"}""", bob).andExpect { status { isNotFound() } }
            review(id, """{"comment":"Ok"}""", admin).andExpect { status { isForbidden() } }
            review(id, """{"comment":"Ok"}""", maria).andExpect { status { isForbidden() } }
        }
    }

    @Nested
    inner class PendingReviews {

        @Test
        fun `a teacher lists their pending reviews, oldest first`() {
            val first = conversation(joao)
            val second = conversation(maria)
            val other = conversation(pedro)
            val notAsked = conversation(maria)
            mockMvc.put("/api/conversations/$notAsked/share") { auth("alpha", maria) }
            tick()
            requestReview(second)
            tick()
            requestReview(first, joao)
            requestReview(other, pedro)

            mockMvc.get("/api/conversations?review=REQUESTED") { auth("alpha", ana) }.andExpect {
                status { isOk() }
                jsonPath("$.totalElements") { value(2) }
                jsonPath("$.content[0].id") { value(second) }
                jsonPath("$.content[1].id") { value(first) }
                jsonPath("$.content[0].reviewRequestedAt") { exists() }
            }
            mockMvc.get("/api/conversations") { auth("alpha", ana) }.andExpect { jsonPath("$.content", hasSize<Any>(3)) }
            mockMvc.get("/api/conversations?review=REQUESTED") { auth("alpha", bob) }.andExpect { jsonPath("$.totalElements") { value(1) } }
        }

        @Test
        fun `another school sees no pending review`() {
            requestReview(conversation())
            provisionSchool("beta")
            createTeacher("beta", "carla@beta.com")
            val carla = tokenFor("beta", "carla@beta.com")
            mockMvc.get("/api/conversations?review=REQUESTED") { auth("beta", carla) }.andExpect { jsonPath("$.totalElements") { value(0) } }
        }
    }
}
