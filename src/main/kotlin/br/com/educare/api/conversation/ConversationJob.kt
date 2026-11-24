package br.com.educare.api.conversation

import br.com.educare.api.tenant.TenantContext
import br.com.educare.api.tenant.TenantRepository
import org.slf4j.LoggerFactory
import org.springframework.context.annotation.Profile
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/** Ends abandoned conversations in every school. Off in tests, which call [ConversationService.endIdle]. */
@Component
@Profile("!test")
class ConversationJob(private val tenants: TenantRepository, private val service: ConversationService) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Scheduled(initialDelayString = "PT1M", fixedDelayString = "PT5M")
    fun endIdle() {
        val ids = TenantContext.runAs(TenantContext.ROOT) { tenants.findAll().mapNotNull { it.id } }
        for (id in ids) {
            try {
                val ended = TenantContext.runAs(id) { service.endIdle() }
                if (ended > 0) log.info("School {}: ended {} idle conversation(s)", id, ended)
            } catch (e: Exception) {
                log.error("School {}: could not end idle conversations", id, e)
            }
        }
    }
}
