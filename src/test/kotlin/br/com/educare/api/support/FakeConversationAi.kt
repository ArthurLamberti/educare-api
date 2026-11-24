package br.com.educare.api.support

import br.com.educare.api.common.ServiceUnavailableException
import br.com.educare.api.conversation.ConversationAi
import br.com.educare.api.conversation.ConversationSetup
import br.com.educare.api.conversation.Turn
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Primary
import java.util.concurrent.CopyOnWriteArrayList

/** Stands in for the AI provider: numbered replies, a fixed translation, records what it was asked, can fail. */
class FakeConversationAi : ConversationAi {
    data class ReplyCall(val setup: ConversationSetup, val history: List<Turn>)
    data class TranslateCall(val text: String, val targetLanguage: String)

    val replies = CopyOnWriteArrayList<ReplyCall>()
    val translations = CopyOnWriteArrayList<TranslateCall>()

    /** When true, every call answers like a provider that is down. */
    @Volatile
    var failing = false

    /** Next translation to return. */
    @Volatile
    var translation = "Tradução"

    override fun reply(setup: ConversationSetup, history: List<Turn>): String {
        if (failing) throw ServiceUnavailableException("The AI is not available right now; try again")
        replies += ReplyCall(setup, history)
        return "AI reply ${replies.size}"
    }

    override fun translate(text: String, targetLanguage: String): String {
        if (failing) throw ServiceUnavailableException("The AI is not available right now; try again")
        translations += TranslateCall(text, targetLanguage)
        return translation
    }

    fun reset() {
        replies.clear()
        translations.clear()
        failing = false
        translation = "Tradução"
    }
}

@TestConfiguration(proxyBeanMethods = false)
class ConversationAiTestConfiguration {
    @Bean
    @Primary
    fun fakeConversationAi(): FakeConversationAi = FakeConversationAi()
}
