package br.com.educare.api.conversation

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

/** The AI provider behind [ConversationAi] (`educare.ai.*`). */
@ConfigurationProperties("educare.ai")
data class AiProperties(
    /** Which implementation answers: `claude` is the only one today. */
    val provider: String = "claude",
    val claude: Claude = Claude(),
) {
    data class Claude(
        /** EDUCARE_ANTHROPIC_API_KEY. Blank: the AI is unavailable (503). */
        val apiKey: String = "",
        /** EDUCARE_AI_MODEL. */
        val model: String = "claude-haiku-5-5",
        /** Longest conversation reply, in tokens: the hard limit that keeps replies short. */
        val maxTokens: Long = 300,
        val translationMaxTokens: Long = 600,
        /** EDUCARE_AI_FEEDBACK_MODEL. Blank: the chat [model]. */
        val feedbackModel: String = "",
        val feedbackMaxTokens: Long = 1500,
        /**
         * Turn thinking off, so `max-tokens` is all visible text. Haiku 5.5 accepts it; set false for models
         * that reject it (Sonnet 5.5, Opus 5.5, Fable) and raise `max-tokens`, since thinking then uses part of it.
         */
        val disableThinking: Boolean = true,
        val timeout: Duration = Duration.ofSeconds(30),
        val maxRetries: Int = 2,
    ) {
        /** The model that writes feedback on conversations. */
        val effectiveFeedbackModel: String get() = feedbackModel.ifBlank { model }
    }
}
