package br.com.educare.api.conversation

import br.com.educare.api.common.ServiceUnavailableException
import com.anthropic.client.AnthropicClient
import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.core.RequestOptions
import com.anthropic.core.JsonValue
import com.anthropic.errors.AnthropicException
import com.anthropic.models.messages.JsonOutputFormat
import com.anthropic.models.messages.CacheControlEphemeral
import com.anthropic.models.messages.Message
import com.anthropic.models.messages.MessageCreateParams
import com.anthropic.models.messages.OutputConfig
import com.anthropic.models.messages.StopReason
import com.anthropic.models.messages.TextBlockParam
import com.anthropic.models.messages.ThinkingConfigDisabled
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.DisposableBean
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import tools.jackson.core.JacksonException
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

/**
 * Claude (Anthropic) as the conversation partner, through the official Java SDK. Replies are capped by
 * `max-tokens` with thinking off, so the whole budget is visible text and the cap really limits the length.
 * Message contents are never logged.
 */
@Component
@ConditionalOnProperty(prefix = "educare.ai", name = ["provider"], havingValue = "claude", matchIfMissing = true)
class ClaudeConversationAi(private val properties: AiProperties) : ConversationAi, DisposableBean {
    private val log = LoggerFactory.getLogger(javaClass)

    private val settings get() = properties.claude

    /** Built on first use, so a missing key only matters when someone talks. */
    private val client: AnthropicClient? by lazy {
        if (settings.apiKey.isBlank()) null
        else AnthropicOkHttpClient.builder()
            .apiKey(settings.apiKey)
            .timeout(settings.timeout)
            .maxRetries(settings.maxRetries)
            .build()
    }

    override fun reply(setup: ConversationSetup, history: List<Turn>): String {
        val reply = call(replyParams(setup, history), "reply")
        val text = reply.text()
        return if (reply.stopReason().orElse(null) == StopReason.MAX_TOKENS) cutToLastSentence(text) else text
    }

    override fun translate(text: String, targetLanguage: String): String =
        call(translationParams(text, targetLanguage), "translation").text()

    override fun feedback(setup: ConversationSetup, history: List<Turn>, targetLanguage: String): FeedbackResult {
        val message = call(feedbackParams(setup, history, targetLanguage), "feedback")
        if (message.stopReason().orElse(null) == StopReason.MAX_TOKENS) {
            log.warn("AI feedback was cut by the token limit")
            throw unavailable()
        }
        val draft = parseFeedback(message.text()) ?: run {
            log.warn("AI feedback could not be read")
            throw unavailable()
        }
        return FeedbackResult(draft, settings.effectiveFeedbackModel)
    }

    /** The request for the next reply; public for tests (no network needed). */
    fun replyParams(setup: ConversationSetup, history: List<Turn>): MessageCreateParams {
        val builder = base(settings.maxTokens)
            .systemOfTextBlockParams(listOf(cachedText(ConversationPrompts.system(setup))))
        // The API needs a user turn first: the opening instruction starts every conversation.
        builder.addUserMessage(ConversationPrompts.opening(setup))
        for (turn in history) {
            when (turn.author) {
                Author.AI -> builder.addAssistantMessage(turn.content)
                Author.STUDENT -> builder.addUserMessage(turn.content)
            }
        }
        return builder.build()
    }

    fun translationParams(text: String, targetLanguage: String): MessageCreateParams =
        base(settings.translationMaxTokens)
            .system(ConversationPrompts.translationSystem(targetLanguage))
            .addUserMessage(text)
            .build()

    /** The whole conversation as one user message, answered with JSON in [FEEDBACK_SCHEMA]. */
    fun feedbackParams(setup: ConversationSetup, history: List<Turn>, targetLanguage: String): MessageCreateParams =
        base(settings.feedbackMaxTokens, settings.effectiveFeedbackModel, FEEDBACK_FORMAT)
            .system(ConversationPrompts.feedbackSystem(setup, targetLanguage))
            .addUserMessage(ConversationPrompts.feedbackRequest(history, targetLanguage))
            .build()

    private fun base(maxTokens: Long, model: String = settings.model, format: JsonOutputFormat? = null): MessageCreateParams.Builder =
        MessageCreateParams.builder()
            .model(model)
            .maxTokens(maxTokens)
            .outputConfig(OutputConfig.builder().effort(OutputConfig.Effort.LOW).apply { format?.let { format(it) } }.build())
            .apply { if (settings.disableThinking) thinking(ThinkingConfigDisabled.builder().build()) }

    private fun cachedText(text: String) =
        TextBlockParam.builder().text(text).cacheControl(CacheControlEphemeral.builder().build()).build()

    private fun call(params: MessageCreateParams, what: String): Message {
        val client = client ?: throw ServiceUnavailableException("Conversation practice is not configured")
        val message = try {
            client.messages().create(params, RequestOptions.none())
        } catch (e: AnthropicException) {
            log.warn("AI {} failed: {}", what, e.javaClass.simpleName + (e.message?.let { ": $it" } ?: ""))
            throw unavailable()
        } catch (e: RuntimeException) {
            log.warn("AI {} failed: {}", what, e.javaClass.simpleName)
            throw unavailable()
        }
        val usage = message.usage()
        log.debug(
            "AI {}: {} in ({} cached), {} out",
            what, usage.inputTokens(), usage.cacheReadInputTokens().orElse(0), usage.outputTokens(),
        )
        if (message.stopReason().orElse(null) == StopReason.REFUSAL) {
            log.warn("AI {} refused ({})", what, message.stopDetails().map { it.category().toString() }.orElse("no category"))
            throw unavailable()
        }
        if (message.text().isBlank()) {
            log.warn("AI {} came back empty", what)
            throw unavailable()
        }
        return message
    }

    private fun Message.text(): String =
        content().mapNotNull { block -> block.text().map { it.text() }.orElse(null) }.joinToString("").trim()

    private fun unavailable() = ServiceUnavailableException("The AI is not available right now; try again")

    companion object {
        private val json: JsonMapper = JsonMapper.builder().build()

        private fun obj(properties: Map<String, Any>) = mapOf(
            "type" to "object",
            "properties" to properties,
            "required" to properties.keys.toList(),
            "additionalProperties" to false,
        )

        private val string = mapOf("type" to "string")

        private fun list(items: Any) = mapOf("type" to "array", "items" to items)

        /** Structured output does not take list sizes: the prompt asks for them and [parseFeedback] enforces them. */
        val FEEDBACK_SCHEMA: Map<String, Any> = obj(
            linkedMapOf(
                "strengths" to list(string),
                "mistakes" to list(obj(linkedMapOf("original" to string, "correction" to string, "explanation" to string))),
                "vocabulary" to list(obj(linkedMapOf("term" to string, "meaning" to string, "example" to string))),
                "tip" to string,
                "estimatedLevel" to mapOf("anyOf" to listOf(mapOf("type" to "string", "enum" to FeedbackLimits.LEVELS), mapOf("type" to "null"))),
            ),
        )

        private val FEEDBACK_FORMAT: JsonOutputFormat = JsonOutputFormat.builder()
            .schema(
                JsonOutputFormat.Schema.builder()
                    .apply { FEEDBACK_SCHEMA.forEach { (key, value) -> putAdditionalProperty(key, JsonValue.from(value)) } }
                    .build(),
            )
            .build()

        private fun sameText(a: String, b: String): Boolean {
            fun norm(s: String) = s.lowercase().filter { it.isLetterOrDigit() || it.isWhitespace() }.split(Regex("\\s+")).filter { it.isNotEmpty() }
            return norm(a) == norm(b)
        }

        /**
         * The feedback in [text], with lists cut to their limits and an unknown level dropped; null when it is not
         * JSON or has no strength or no tip. Items with a blank field are skipped.
         */
        fun parseFeedback(text: String): FeedbackDraft? {
            val root = try {
                json.readTree(text)
            } catch (e: JacksonException) {
                return null
            }
            if (root == null || !root.isObject) return null
            fun JsonNode.str(field: String): String? = get(field)?.takeIf { it.isString }?.asString()?.trim()?.ifEmpty { null }
            fun items(field: String): List<JsonNode> = root.get(field)?.takeIf { it.isArray }?.let { array -> (0 until array.size()).map { array.get(it) } } ?: emptyList()

            val strengths = items("strengths").mapNotNull { node -> node.takeIf { it.isString }?.asString()?.trim()?.ifEmpty { null } }
                .take(FeedbackLimits.MAX_STRENGTHS)
            val tip = root.str("tip")
            if (strengths.isEmpty() || tip == null) return null
            val mistakes = items("mistakes").mapNotNull { node ->
                val original = node.str("original") ?: return@mapNotNull null
                val correction = node.str("correction") ?: return@mapNotNull null
                // Smaller models sometimes list a correct sentence as its own "correction".
                if (sameText(original, correction)) return@mapNotNull null
                FeedbackMistake(original, correction, node.str("explanation") ?: "")
            }.take(FeedbackLimits.MAX_MISTAKES)
            val vocabulary = items("vocabulary").mapNotNull { node ->
                val term = node.str("term") ?: return@mapNotNull null
                val meaning = node.str("meaning") ?: return@mapNotNull null
                FeedbackVocabulary(term, meaning, node.str("example") ?: "")
            }.take(FeedbackLimits.MAX_VOCABULARY)
            val level = root.str("estimatedLevel")?.uppercase()?.takeIf { it in FeedbackLimits.LEVELS }
            return FeedbackDraft(strengths, mistakes, vocabulary, tip, level)
        }
    }

    override fun destroy() {
        if (settings.apiKey.isNotBlank()) client?.close()
    }
}
