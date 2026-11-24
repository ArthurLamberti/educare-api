package br.com.educare.api.conversation

import br.com.educare.api.support.IntegrationTest
import br.com.educare.api.support.auth
import br.com.educare.api.support.json
import br.com.educare.api.tenant.TenantContext
import org.hamcrest.Matchers.contains
import org.hamcrest.Matchers.hasSize
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Change 19: conversation practice with the AI (the AI is [br.com.educare.api.support.FakeConversationAi]). */
class ConversationTest : IntegrationTest() {

    @Autowired lateinit var service: ConversationService

    lateinit var ana: String
    lateinit var bob: String
    lateinit var admin: String
    lateinit var maria: String
    lateinit var joao: String
    var mariaId = 0L
    var joaoId = 0L
    var pedroId = 0L

    /** 10:00 in São Paulo, the school's time zone. */
    private val t0 = Instant.parse("2026-11-24T13:00:00Z")

    @BeforeEach
    fun school() {
        provisionSchool("alpha")
        createTeacher("alpha", "ana@alpha.com")
        createTeacher("alpha", "bob@alpha.com")
        ana = tokenFor("alpha", "ana@alpha.com")
        bob = tokenFor("alpha", "bob@alpha.com")
        admin = tokenFor("alpha")
        mariaId = createStudent("alpha", ana, "maria@alpha.com", name = "Maria Silva")
        joaoId = createStudent("alpha", ana, "joao@alpha.com", name = "João")
        pedroId = createStudent("alpha", bob, "pedro@alpha.com", name = "Pedro")
        maria = tokenFor("alpha", "maria@alpha.com")
        joao = tokenFor("alpha", "joao@alpha.com")
        clock.now = t0
        // Most tests start several conversations; the daily limit has its own tests.
        jdbc.update("UPDATE students SET conversations_per_day = 50")
    }

    private fun at(seconds: Long) {
        clock.now = t0.plusSeconds(seconds)
    }

    private fun platformTopicId(title: String) =
        jdbc.queryForObject("SELECT id FROM platform_conversation_topics WHERE title = ?", Long::class.java, title)

    private fun start(token: String = maria, body: String = """{"language":"en","topicId":${platformTopicId("Travelling")}}""") =
        mockMvc.post("/api/conversations") {
            auth("alpha", token)
            json(body)
        }

    private fun startId(token: String = maria, body: String? = null): Long {
        val response = (if (body == null) start(token) else start(token, body)).andReturn().response
        assertEquals(201, response.status, response.contentAsString)
        return jsonMapper.readTree(response.contentAsString).get("conversation").get("id").asLong()
    }

    private fun send(id: Long, content: String = "Hello!", token: String = maria) = mockMvc.post("/api/conversations/$id/messages") {
        auth("alpha", token)
        json(jsonMapper.writeValueAsString(mapOf("content" to content)))
    }

    private fun get(id: Long, token: String = maria) = mockMvc.get("/api/conversations/$id") { auth("alpha", token) }

    private fun end(id: Long, token: String = maria) = mockMvc.post("/api/conversations/$id/end") { auth("alpha", token) }

    private fun share(id: Long, token: String = maria) = mockMvc.put("/api/conversations/$id/share") { auth("alpha", token) }

    private fun translate(id: Long, messageId: Long, token: String = maria) =
        mockMvc.post("/api/conversations/$id/messages/$messageId/translation") { auth("alpha", token) }

    private fun messageIds(id: Long): List<Long> {
        val messages = jsonMapper.readTree(get(id).andReturn().response.contentAsString).get("messages")
        return (0 until messages.size()).map { messages.get(it).get("id").asLong() }
    }

    private fun conversationCount() = jdbc.queryForObject("SELECT count(*) FROM conversations", Long::class.java)

    private fun ResultActionsDsl.ok() = andExpect { status { isCreated() } }

    @Nested
    inner class Starting {

        @Test
        fun `a student starts on a suggested topic and the AI opens`() {
            start().andExpect {
                status { isCreated() }
                jsonPath("$.conversation.topic") { value("Travelling") }
                jsonPath("$.conversation.topicSource") { value("PLATFORM") }
                jsonPath("$.conversation.language") { value("en") }
                jsonPath("$.conversation.status") { value("OPEN") }
                jsonPath("$.conversation.durationSeconds") { value(0) }
                jsonPath("$.conversation.minimumSeconds") { value(420) }
                jsonPath("$.conversation.minimumMessages") { value(6) }
                jsonPath("$.conversation.completed") { value(false) }
                jsonPath("$.messages", hasSize<Any>(1))
                jsonPath("$.messages[0].author") { value("AI") }
                jsonPath("$.messages[0].content") { value("AI reply 1") }
            }
            val call = conversationAi.replies.single()
            assertEquals(emptyList(), call.history)
            assertEquals("Travelling", call.setup.topic)
            assertEquals("English", call.setup.language)
            assertEquals("Brazilian Portuguese", call.setup.nativeLanguage)
            assertEquals("Maria", call.setup.studentFirstName)
            assertEquals(null, call.setup.level)
        }

        @Test
        fun `a student talks about their own topic, at a level, in another language`() {
            val a2 = jdbc.queryForObject("SELECT id FROM levels WHERE code = 'A2'", Long::class.java)
            start(body = """{"language":"es","customTopic":"  The last book I read ","levelId":$a2}""").andExpect {
                status { isCreated() }
                jsonPath("$.conversation.topic") { value("The last book I read") }
                jsonPath("$.conversation.topicSource") { value("CUSTOM") }
                jsonPath("$.conversation.topicId") { doesNotExist() }
                jsonPath("$.conversation.level.code") { value("A2") }
            }
            assertEquals("Spanish", conversationAi.replies.single().setup.language)
            assertEquals("A2", conversationAi.replies.single().setup.level)
        }

        @Test
        fun `the teacher's own topic can be chosen, another teacher's cannot`() {
            val anas = mockMvc.post("/api/conversation-topics") {
                auth("alpha", ana)
                json("""{"title":"My weekend","description":"What you did."}""")
            }.andReturn().response.contentAsString.let { jsonMapper.readTree(it).get("id").asLong() }
            val bobs = mockMvc.post("/api/conversation-topics") {
                auth("alpha", bob)
                json("""{"title":"Bob's topic"}""")
            }.andReturn().response.contentAsString.let { jsonMapper.readTree(it).get("id").asLong() }

            start(body = """{"language":"en","topicId":$anas}""").andExpect {
                status { isCreated() }
                jsonPath("$.conversation.topicSource") { value("TEACHER") }
                jsonPath("$.conversation.topicDescription") { value("What you did.") }
            }
            start(body = """{"language":"en","topicId":$bobs}""").andExpect {
                status { isBadRequest() }
                jsonPath("$.errors.topicId") { exists() }
            }
        }

        @Test
        fun `a deleted topic stays in the conversations that used it`() {
            val topic = mockMvc.post("/api/conversation-topics") {
                auth("alpha", ana)
                json("""{"title":"My weekend"}""")
            }.andReturn().response.contentAsString.let { jsonMapper.readTree(it).get("id").asLong() }
            val id = startId(body = """{"language":"en","topicId":$topic}""")
            mockMvc.delete("/api/conversation-topics/$topic") { auth("alpha", ana) }.andExpect { status { isNoContent() } }
            get(id).andExpect { jsonPath("$.conversation.topic") { value("My weekend") } }
        }

        @Test
        fun `invalid requests are refused`() {
            val travelling = platformTopicId("Travelling")
            start(body = """{"topicId":$travelling}""").andExpect {
                status { isBadRequest() }
                jsonPath("$.errors.language") { exists() }
            }
            start(body = """{"language":"xx","topicId":$travelling}""").andExpect { jsonPath("$.errors.language") { exists() } }
            start(body = """{"language":"en","topicId":$travelling,"customTopic":"Mine"}""").andExpect { jsonPath("$.errors.topic") { exists() } }
            start(body = """{"language":"en"}""").andExpect { jsonPath("$.errors.topic") { exists() } }
            start(body = """{"language":"en","customTopic":"   "}""").andExpect { jsonPath("$.errors.topic") { exists() } }
            start(body = """{"language":"en","customTopic":"${"x".repeat(201)}"}""").andExpect { jsonPath("$.errors.customTopic") { exists() } }
            start(body = """{"language":"en","topicId":999999}""").andExpect { jsonPath("$.errors.topicId") { exists() } }
            start(body = """{"language":"en","topicId":$travelling,"levelId":999}""").andExpect { jsonPath("$.errors.levelId") { exists() } }
            assertEquals(0, conversationCount())
        }

        @Test
        fun `only students start conversations`() {
            start(token = ana).andExpect { status { isForbidden() } }
            start(token = admin).andExpect { status { isForbidden() } }
        }

        @Test
        fun `when the AI is unavailable nothing is created`() {
            conversationAi.failing = true
            start().andExpect { status { isServiceUnavailable() } }
            assertEquals(0, conversationCount())
        }

        @Test
        fun `starting another conversation ends the open one`() {
            val first = startId()
            at(60)
            val second = startId()
            get(first).andExpect {
                jsonPath("$.conversation.status") { value("ENDED") }
                jsonPath("$.conversation.endedAt") { value("2026-11-24T13:01:00Z") }
            }
            get(second).andExpect { jsonPath("$.conversation.status") { value("OPEN") } }
        }

        @Test
        fun `a failed start keeps the open conversation open`() {
            val first = startId()
            conversationAi.failing = true
            start().andExpect { status { isServiceUnavailable() } }
            get(first).andExpect { jsonPath("$.conversation.status") { value("OPEN") } }
        }
    }

    @Nested
    inner class Talking {

        @Test
        fun `the student's message and the AI's reply are stored in order`() {
            val id = startId()
            at(30)
            send(id, "I went to the beach last weekend").andExpect {
                status { isCreated() }
                jsonPath("$.message.author") { value("STUDENT") }
                jsonPath("$.message.content") { value("I went to the beach last weekend") }
                jsonPath("$.message.position") { value(1) }
                jsonPath("$.reply.author") { value("AI") }
                jsonPath("$.reply.content") { value("AI reply 2") }
                jsonPath("$.reply.position") { value(2) }
                jsonPath("$.conversation.messageCount") { value(3) }
                jsonPath("$.conversation.studentMessageCount") { value(1) }
                jsonPath("$.conversation.durationSeconds") { value(30) }
            }
            get(id).andExpect {
                jsonPath("$.messages[*].author", contains("AI", "STUDENT", "AI"))
                jsonPath("$.messages[*].content", contains("AI reply 1", "I went to the beach last weekend", "AI reply 2"))
            }
            val history = conversationAi.replies.last().history
            assertEquals(listOf(Author.AI, Author.STUDENT), history.map { it.author })
            assertEquals("I went to the beach last weekend", history.last().content)
        }

        @Test
        fun `an ended conversation takes no messages`() {
            val id = startId()
            end(id)
            at(10)
            send(id).andExpect { status { isConflict() } }
        }

        @Test
        fun `messages are checked`() {
            val id = startId()
            send(id, "x".repeat(2001)).andExpect {
                status { isBadRequest() }
                jsonPath("$.errors.content") { exists() }
            }
            send(id, "  ").andExpect { jsonPath("$.errors.content") { exists() } }
        }

        @Test
        fun `messages sent too fast are refused`() {
            val id = startId()
            at(10)
            send(id).ok()
            at(11)
            send(id).andExpect {
                status { isTooManyRequests() }
                header { string("Retry-After", "2") }
            }
            at(13)
            send(id).ok()
            get(id).andExpect { jsonPath("$.conversation.studentMessageCount") { value(2) } }
        }

        @Test
        fun `when the AI fails the message is not stored`() {
            val id = startId()
            at(10)
            conversationAi.failing = true
            send(id).andExpect { status { isServiceUnavailable() } }
            get(id).andExpect {
                jsonPath("$.messages", hasSize<Any>(1))
                jsonPath("$.conversation.studentMessageCount") { value(0) }
            }
            conversationAi.failing = false
            send(id).ok()
        }

        @Test
        fun `a conversation that reaches the message limit ends`() {
            val id = startId()
            jdbc.update("UPDATE conversations SET message_count = 199 WHERE id = ?", id)
            at(10)
            send(id).andExpect { status { isConflict() } }
            get(id).andExpect { jsonPath("$.conversation.status") { value("ENDED") } }
        }

        @Test
        fun `only the owner talks`() {
            val id = startId()
            at(10)
            send(id, token = joao).andExpect { status { isNotFound() } }
            send(id, token = ana).andExpect { status { isForbidden() } }
        }
    }

    @Nested
    inner class SevenMinuteGoal {

        private fun sendAt(id: Long, vararg seconds: Long) {
            for (s in seconds) {
                at(s)
                send(id).ok()
            }
        }

        @Test
        fun `exactly seven minutes with enough messages completes it`() {
            val id = startId()
            sendAt(id, 60, 120, 180, 240, 300, 360)
            get(id).andExpect {
                jsonPath("$.conversation.durationSeconds") { value(360) }
                jsonPath("$.conversation.completed") { value(false) }
            }
            sendAt(id, 420)
            get(id).andExpect {
                jsonPath("$.conversation.durationSeconds") { value(420) }
                jsonPath("$.conversation.completed") { value(true) }
                jsonPath("$.conversation.completedAt") { value("2026-11-24T13:07:00Z") }
            }
        }

        @Test
        fun `completed at 7 minutes 10 seconds with 8 messages, still open`() {
            val id = startId()
            sendAt(id, 60, 120, 180, 240, 300, 360, 420)
            at(430)
            send(id).andExpect {
                jsonPath("$.conversation.durationSeconds") { value(430) }
                jsonPath("$.conversation.studentMessageCount") { value(8) }
                jsonPath("$.conversation.completed") { value(true) }
                jsonPath("$.conversation.status") { value("OPEN") }
            }
        }

        @Test
        fun `long gaps count for 2 minutes each`() {
            val id = startId()
            sendAt(id, 300, 600, 900, 1200, 1500, 1800)
            get(id).andExpect {
                jsonPath("$.conversation.durationSeconds") { value(720) }
                jsonPath("$.conversation.completed") { value(true) }
            }
        }

        @Test
        fun `few messages spread over 7 minutes do not complete it`() {
            val id = startId()
            sendAt(id, 60, 420)
            get(id).andExpect {
                jsonPath("$.conversation.durationSeconds") { value(180) }
                jsonPath("$.conversation.completed") { value(false) }
            }
        }

        @Test
        fun `enough time but too few messages waits for the sixth message`() {
            val id = startId()
            sendAt(id, 120, 240, 360, 480, 600)
            get(id).andExpect {
                jsonPath("$.conversation.durationSeconds") { value(600) }
                jsonPath("$.conversation.completed") { value(false) }
            }
            sendAt(id, 610)
            get(id).andExpect { jsonPath("$.conversation.completed") { value(true) } }
        }

        @Test
        fun `waiting does not count`() {
            val id = startId()
            sendAt(id, 60)
            at(660)
            get(id).andExpect {
                jsonPath("$.conversation.durationSeconds") { value(60) }
                jsonPath("$.conversation.completed") { value(false) }
            }
        }

        @Test
        fun `once completed it stays completed after ending`() {
            val id = startId()
            sendAt(id, 60, 120, 180, 240, 300, 360, 420, 480)
            end(id).andExpect {
                status { isOk() }
                jsonPath("$.status") { value("ENDED") }
                jsonPath("$.completed") { value(true) }
            }
        }
    }

    @Nested
    inner class Translation {

        @Test
        fun `the student gets an AI message in Portuguese, made once`() {
            val id = startId()
            val opening = messageIds(id).single()
            conversationAi.translation = "O que você fez no último fim de semana?"
            translate(id, opening).andExpect {
                status { isOk() }
                jsonPath("$.messageId") { value(opening) }
                jsonPath("$.translation") { value("O que você fez no último fim de semana?") }
            }
            translate(id, opening).andExpect { jsonPath("$.translation") { value("O que você fez no último fim de semana?") } }
            assertEquals(1, conversationAi.translations.size)
            assertEquals("AI reply 1", conversationAi.translations.single().text)
            assertEquals("Brazilian Portuguese", conversationAi.translations.single().targetLanguage)
            get(id).andExpect { jsonPath("$.messages[0].translation") { value("O que você fez no último fim de semana?") } }
        }

        @Test
        fun `translations do not count as conversation`() {
            val id = startId()
            at(30)
            send(id).ok()
            val (first, _, reply) = messageIds(id)
            at(100)
            translate(id, first)
            translate(id, reply)
            translate(id, first)
            get(id).andExpect {
                jsonPath("$.conversation.durationSeconds") { value(30) }
                jsonPath("$.conversation.messageCount") { value(3) }
                jsonPath("$.conversation.studentMessageCount") { value(1) }
            }
            // Not a student message, so it does not trigger the 3-second rule either.
            at(31)
            translate(id, reply).andExpect { status { isOk() } }
        }

        @Test
        fun `only AI messages, and not in a Portuguese conversation`() {
            val id = startId()
            at(10)
            send(id).ok()
            translate(id, messageIds(id)[1]).andExpect { status { isConflict() } }

            val pt = startId(body = """{"language":"pt","customTopic":"Futebol"}""")
            translate(pt, messageIds(pt).single()).andExpect { status { isConflict() } }
        }

        @Test
        fun `works after the conversation ended`() {
            val id = startId()
            end(id)
            translate(id, messageIds(id).single()).andExpect { status { isOk() } }
        }

        @Test
        fun `only the owner, and never for a message of another conversation`() {
            val id = startId()
            val opening = messageIds(id).single()
            translate(id, opening, token = joao).andExpect { status { isNotFound() } }
            translate(id, opening, token = ana).andExpect { status { isNotFound() } }
            val joaos = startId(token = joao)
            translate(id, 999999).andExpect { status { isNotFound() } }
            val joaoMessage = jsonMapper.readTree(get(joaos, joao).andReturn().response.contentAsString).get("messages")[0].get("id").asLong()
            translate(id, joaoMessage).andExpect { status { isNotFound() } }
        }

        @Test
        fun `when the AI fails nothing is stored`() {
            val id = startId()
            val opening = messageIds(id).single()
            conversationAi.failing = true
            translate(id, opening).andExpect { status { isServiceUnavailable() } }
            get(id).andExpect { jsonPath("$.messages[0].translation") { doesNotExist() } }
        }
    }

    @Nested
    inner class Ending {

        @Test
        fun `the student ends a conversation early, and again with no change`() {
            val id = startId()
            at(240)
            end(id).andExpect {
                status { isOk() }
                jsonPath("$.status") { value("ENDED") }
                jsonPath("$.endedAt") { value("2026-11-24T13:04:00Z") }
                jsonPath("$.completed") { value(false) }
            }
            at(300)
            end(id).andExpect { jsonPath("$.endedAt") { value("2026-11-24T13:04:00Z") } }
        }

        @Test
        fun `an abandoned conversation is ended at its last activity`() {
            val id = startId()
            at(60)
            send(id).ok()
            at(60 + 29 * 60)
            assertEquals(0, endIdle())
            at(60 + 31 * 60)
            assertEquals(1, endIdle())
            get(id).andExpect {
                jsonPath("$.conversation.status") { value("ENDED") }
                jsonPath("$.conversation.endedAt") { value("2026-11-24T13:01:00Z") }
            }
            send(id).andExpect { status { isConflict() } }
        }

        private fun endIdle(): Int {
            val tenant = jdbc.queryForObject("SELECT id FROM tenants WHERE slug = 'alpha'", Long::class.java)
            return TenantContext.runAs(requireNotNull(tenant)) { service.endIdle() }
        }
    }

    @Nested
    inner class DailyLimit {

        @BeforeEach
        fun defaultLimit() {
            jdbc.update("UPDATE students SET conversations_per_day = NULL")
        }

        private fun limit(studentId: Long, value: String, token: String = ana) = mockMvc.put("/api/students/$studentId/conversation-limit") {
            auth("alpha", token)
            json("""{"conversationsPerDay":$value}""")
        }

        private fun quota(token: String = maria) = mockMvc.get("/api/conversations/quota") { auth("alpha", token) }

        @Test
        fun `one conversation per day by default, again the next day`() {
            quota().andExpect {
                status { isOk() }
                jsonPath("$.limit") { value(1) }
                jsonPath("$.usedToday") { value(0) }
                jsonPath("$.remaining") { value(1) }
            }
            startId()
            start().andExpect {
                status { isTooManyRequests() }
                jsonPath("$.code") { value("CONVERSATION_LIMIT_REACHED") }
            }
            assertEquals(1, conversationCount())
            // 23:59 in São Paulo is still today...
            clock.now = Instant.parse("2026-11-25T02:59:00Z")
            start().andExpect { status { isTooManyRequests() } }
            // ...and 00:00 is a new day.
            clock.now = Instant.parse("2026-11-25T03:00:00Z")
            start().andExpect { status { isCreated() } }
        }

        @Test
        fun `a larger limit applies right away`() {
            startId()
            limit(mariaId, "3").andExpect { status { isNoContent() } }
            mockMvc.get("/api/students/$mariaId") { auth("alpha", ana) }.andExpect {
                jsonPath("$.conversationsPerDay") { value(3) }
                jsonPath("$.effectiveConversationsPerDay") { value(3) }
            }
            quota().andExpect {
                jsonPath("$.limit") { value(3) }
                jsonPath("$.usedToday") { value(1) }
                jsonPath("$.remaining") { value(2) }
            }
            at(10); startId()
            at(20); startId()
            at(30); start().andExpect { status { isTooManyRequests() } }
        }

        @Test
        fun `null goes back to the default and 0 blocks`() {
            limit(mariaId, "3")
            limit(mariaId, "null").andExpect { status { isNoContent() } }
            mockMvc.get("/api/students/$mariaId") { auth("alpha", ana) }.andExpect {
                jsonPath("$.conversationsPerDay") { doesNotExist() }
                jsonPath("$.effectiveConversationsPerDay") { value(1) }
            }
            limit(mariaId, "0", token = admin).andExpect { status { isNoContent() } }
            start().andExpect { status { isTooManyRequests() } }
        }

        @Test
        fun `who can change it`() {
            limit(pedroId, "3").andExpect { status { isNotFound() } }
            limit(mariaId, "3", token = maria).andExpect { status { isForbidden() } }
            limit(mariaId, "51").andExpect {
                status { isBadRequest() }
                jsonPath("$.errors.conversationsPerDay") { exists() }
            }
            limit(mariaId, "-1").andExpect { jsonPath("$.errors.conversationsPerDay") { exists() } }
        }
    }

    @Nested
    inner class HistoryAndSharing {

        @Test
        fun `a student lists their conversations newest first and reads them`() {
            val first = startId()
            at(60); val second = startId(body = """{"language":"fr","customTopic":"Paris"}""")
            at(120); val third = startId()
            startId(token = joao)
            mockMvc.get("/api/conversations") { auth("alpha", maria) }.andExpect {
                status { isOk() }
                jsonPath("$.content[*].id", contains(third.toInt(), second.toInt(), first.toInt()))
                jsonPath("$.content[1].language") { value("fr") }
                jsonPath("$.content[0].studentName") { value("Maria Silva") }
                jsonPath("$.content[0].messages") { doesNotExist() }
                jsonPath("$.totalElements") { value(3) }
            }
            get(second).andExpect {
                jsonPath("$.messages[0].author") { value("AI") }
                jsonPath("$.messages[0].createdAt") { value("2026-11-24T13:01:00Z") }
            }
            get(second, token = joao).andExpect { status { isNotFound() } }
        }

        @Test
        fun `teachers and admins see only shared conversations`() {
            val shared = startId()
            end(shared)
            share(shared).andExpect { status { isNoContent() } }
            at(60)
            val private = startId()
            end(private)
            startId(token = joao)

            mockMvc.get("/api/conversations") {
                auth("alpha", ana)
                param("studentId", mariaId.toString())
            }.andExpect {
                jsonPath("$.content[*].id", contains(shared.toInt()))
                jsonPath("$.content[0].shared") { value(true) }
                jsonPath("$.content[0].sharedAt") { value("2026-11-24T13:00:00Z") }
            }
            get(shared, token = ana).andExpect {
                status { isOk() }
                jsonPath("$.messages", hasSize<Any>(1))
            }
            get(private, token = ana).andExpect { status { isNotFound() } }
            mockMvc.get("/api/conversations") { auth("alpha", bob) }.andExpect { jsonPath("$.content", hasSize<Any>(0)) }
            get(shared, token = bob).andExpect { status { isNotFound() } }
            mockMvc.get("/api/conversations") { auth("alpha", admin) }.andExpect { jsonPath("$.content[*].id", contains(shared.toInt())) }
            get(shared, token = admin).andExpect { status { isOk() } }
        }

        @Test
        fun `the student's current teacher reads shared conversations`() {
            val id = startId()
            end(id)
            share(id)
            mockMvc.put("/api/students/$mariaId") {
                auth("alpha", admin)
                json("""{"name":"Maria Silva","email":"maria@alpha.com","teacherId":${teacherId("bob@alpha.com")}}""")
            }.andExpect { status { isOk() } }
            get(id, token = bob).andExpect { status { isOk() } }
            get(id, token = ana).andExpect { status { isNotFound() } }
        }

        @Test
        fun `unsharing hides it again`() {
            val id = startId()
            end(id)
            share(id)
            share(id).andExpect { status { isNoContent() } }
            mockMvc.delete("/api/conversations/$id/share") { auth("alpha", maria) }.andExpect { status { isNoContent() } }
            mockMvc.delete("/api/conversations/$id/share") { auth("alpha", maria) }.andExpect { status { isNoContent() } }
            get(id, token = ana).andExpect { status { isNotFound() } }
            get(id).andExpect { jsonPath("$.conversation.shared") { value(false) } }
        }

        @Test
        fun `open conversations cannot be shared, and only by their student`() {
            val id = startId()
            share(id).andExpect { status { isConflict() } }
            end(id)
            share(id, token = ana).andExpect { status { isForbidden() } }
            share(id, token = joao).andExpect { status { isNotFound() } }
        }

        @Test
        fun `another school sees nothing`() {
            val id = startId()
            end(id)
            share(id)
            provisionSchool("beta")
            val betaAdmin = tokenFor("beta")
            mockMvc.get("/api/conversations/$id") { auth("beta", betaAdmin) }.andExpect { status { isNotFound() } }
            mockMvc.get("/api/conversations") { auth("beta", betaAdmin) }.andExpect { jsonPath("$.content", hasSize<Any>(0)) }
        }

        private fun teacherId(email: String) = jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long::class.java, email)
    }

    @Test
    fun `the AI only gets the student's first name`() {
        startId()
        assertTrue(conversationAi.replies.none { "Silva" in it.setup.studentFirstName })
    }
}
