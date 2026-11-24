package br.com.educare.api.conversation

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

/** Rules of conversation practice (`educare.conversation.*`). */
@ConfigurationProperties("educare.conversation")
data class ConversationProperties(
    /** Active time a conversation needs to be completed. */
    val minimumDuration: Duration = Duration.ofMinutes(7),
    /** Student messages a conversation needs to be completed. */
    val minimumMessages: Int = 6,
    /** Longest interval between two student messages that counts as conversation time. */
    val maxGap: Duration = Duration.ofMinutes(2),
    /** Shortest time between two student messages of the same conversation (else 429). */
    val minMessageInterval: Duration = Duration.ofSeconds(3),
    /** An open conversation without a student message for this long is ended. */
    val idleTimeout: Duration = Duration.ofMinutes(30),
    /** Messages per conversation, the AI's included. */
    val maxMessages: Int = 200,
    /** Conversations a student can start per day, unless the student has their own limit. */
    val defaultConversationsPerDay: Int = 1,
    val maxTopicsPerTeacher: Int = 100,
    /** Student messages an ended conversation needs before the AI gives feedback on it. */
    val feedbackMinStudentMessages: Int = 3,
    /** Language AI messages are translated into, on request; one of [languages]. */
    val translationLanguage: String = "pt",
    /** Languages a student can choose: code to English name, in display order. */
    val languages: Map<String, String> = linkedMapOf("en" to "English"),
) {
    fun languageName(code: String): String? = languages[code]
}
