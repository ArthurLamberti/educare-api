package br.com.educare.api.conversation

import br.com.educare.api.support.IntegrationTest
import br.com.educare.api.support.auth
import br.com.educare.api.support.json
import org.hamcrest.Matchers.contains
import org.hamcrest.Matchers.everyItem
import org.hamcrest.Matchers.hasItem
import org.hamcrest.Matchers.hasSize
import org.hamcrest.Matchers.not
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put

/** Change 19: suggested conversation topics and the languages a student can choose. */
class ConversationTopicTest : IntegrationTest() {

    lateinit var ana: String
    lateinit var bob: String
    lateinit var maria: String

    @BeforeEach
    fun school() {
        provisionSchool("alpha")
        createTeacher("alpha", "ana@alpha.com")
        createTeacher("alpha", "bob@alpha.com")
        ana = tokenFor("alpha", "ana@alpha.com")
        bob = tokenFor("alpha", "bob@alpha.com")
        createStudent("alpha", ana, "maria@alpha.com", name = "Maria")
        maria = tokenFor("alpha", "maria@alpha.com")
    }

    private fun topic(title: String, token: String = ana, description: String? = null) = mockMvc.post("/api/conversation-topics") {
        auth("alpha", token)
        json("""{"title":"$title"${description?.let { ""","description":"$it"""" } ?: ""}}""")
    }

    private fun id(body: String) = jsonMapper.readTree(body).get("id").asLong()

    private fun platformTopicId(title: String) =
        jdbc.queryForObject("SELECT id FROM platform_conversation_topics WHERE title = ?", Long::class.java, title)

    @Test
    fun `a student sees the platform topics followed by their teacher's`() {
        topic("My weekend")
        topic("Bob's topic", token = bob)

        mockMvc.get("/api/conversation-topics") { auth("alpha", maria) }.andExpect {
            status { isOk() }
            jsonPath("$", hasSize<Any>(13))
            jsonPath("$[0].title") { value("Introducing yourself") }
            jsonPath("$[0:12].source", everyItem(org.hamcrest.Matchers.`is`("PLATFORM")))
            jsonPath("$[12].title") { value("My weekend") }
            jsonPath("$[12].source") { value("TEACHER") }
            jsonPath("$[*].title", not(hasItem("Bob's topic")))
        }
    }

    @Test
    fun `inactive platform topics are not offered`() {
        jdbc.update("UPDATE platform_conversation_topics SET active = FALSE WHERE title = 'Shopping'")
        try {
            mockMvc.get("/api/conversation-topics") { auth("alpha", maria) }.andExpect {
                jsonPath("$", hasSize<Any>(11))
                jsonPath("$[*].title", not(hasItem("Shopping")))
            }
        } finally {
            jdbc.update("UPDATE platform_conversation_topics SET active = TRUE WHERE title = 'Shopping'")
        }
    }

    @Test
    fun `a teacher creates, lists, edits and deletes their topics`() {
        val interview = id(topic("  Job interview ", description = "Practise for a real one.").andExpect {
            status { isCreated() }
            jsonPath("$.title") { value("Job interview") }
            jsonPath("$.description") { value("Practise for a real one.") }
            jsonPath("$.source") { value("TEACHER") }
        }.andReturn().response.contentAsString)
        topic("animals")

        mockMvc.get("/api/conversation-topics") { auth("alpha", ana) }.andExpect {
            jsonPath("$[12:].title", contains("animals", "Job interview"))
        }
        mockMvc.put("/api/conversation-topics/$interview") {
            auth("alpha", ana)
            json("""{"title":"JOB INTERVIEW"}""")
        }.andExpect {
            status { isOk() }
            jsonPath("$.title") { value("JOB INTERVIEW") }
            jsonPath("$.description") { doesNotExist() }
        }
        mockMvc.delete("/api/conversation-topics/$interview") { auth("alpha", ana) }.andExpect { status { isNoContent() } }
        mockMvc.get("/api/conversation-topics") { auth("alpha", ana) }.andExpect { jsonPath("$", hasSize<Any>(13)) }
    }

    @Test
    fun `titles are unique per teacher ignoring case and spaces`() {
        topic("Job interview").andExpect { status { isCreated() } }
        topic(" job interview ").andExpect { status { isConflict() } }
        topic("Job interview", token = bob).andExpect { status { isCreated() } }
    }

    @Test
    fun `invalid topics are refused`() {
        topic("").andExpect {
            status { isBadRequest() }
            jsonPath("$.errors.title") { exists() }
        }
        topic("x".repeat(101)).andExpect { jsonPath("$.errors.title") { exists() } }
        topic("Ok", description = "y".repeat(501)).andExpect { jsonPath("$.errors.description") { exists() } }
    }

    @Test
    fun `a teacher has at most 100 topics`() {
        repeat(100) { topic("Topic $it").andExpect { status { isCreated() } } }
        topic("One more").andExpect { status { isConflict() } }
    }

    @Test
    fun `platform topics and other teachers' topics cannot be edited`() {
        val bobs = id(topic("Bob's", token = bob).andReturn().response.contentAsString)
        val shopping = platformTopicId("Shopping")
        mockMvc.put("/api/conversation-topics/$shopping") {
            auth("alpha", ana)
            json("""{"title":"Mine now"}""")
        }.andExpect { status { isNotFound() } }
        mockMvc.delete("/api/conversation-topics/$shopping") { auth("alpha", ana) }.andExpect { status { isNotFound() } }
        mockMvc.put("/api/conversation-topics/$bobs") {
            auth("alpha", ana)
            json("""{"title":"Mine now"}""")
        }.andExpect { status { isNotFound() } }
    }

    @Test
    fun `roles`() {
        val admin = tokenFor("alpha")
        mockMvc.get("/api/conversation-topics") { auth("alpha", admin) }.andExpect { status { isForbidden() } }
        topic("Mine", token = maria).andExpect { status { isForbidden() } }
    }

    @Test
    fun `the supported languages are listed for any signed-in user`() {
        for (token in listOf(maria, ana, tokenFor("alpha"))) {
            mockMvc.get("/api/conversation-languages") { auth("alpha", token) }.andExpect {
                status { isOk() }
                jsonPath("$[*].code", contains("en", "es", "fr", "de", "it", "pt"))
                jsonPath("$[1].name") { value("Spanish") }
            }
        }
    }
}
