package br.com.educare.api.conversation

import br.com.educare.api.common.ServiceUnavailableException
import com.anthropic.client.AnthropicClient
import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.core.RequestOptions
import com.anthropic.errors.AnthropicException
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

    private fun base(maxTokens: Long): MessageCreateParams.Builder =
        MessageCreateParams.builder()
            .model(settings.model)
            .maxTokens(maxTokens)
            .outputConfig(OutputConfig.builder().effort(OutputConfig.Effort.LOW).build())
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

    override fun destroy() {
        if (settings.apiKey.isNotBlank()) client?.close()
    }
}
