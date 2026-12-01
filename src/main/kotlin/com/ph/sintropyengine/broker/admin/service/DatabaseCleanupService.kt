package com.ph.sintropyengine.broker.admin.service

import com.ph.sintropyengine.broker.channel.repository.ChannelLinkRepository
import com.ph.sintropyengine.broker.channel.repository.ChannelRepository
import com.ph.sintropyengine.broker.consumption.repository.CircuitBreakerRepository
import com.ph.sintropyengine.broker.consumption.repository.DeadLetterQueueRepository
import com.ph.sintropyengine.broker.consumption.repository.MessageRepository
import com.ph.sintropyengine.broker.iac.repository.IaCRepository
import com.ph.sintropyengine.broker.producer.repository.ProducerRepository
import io.quarkus.arc.profile.IfBuildProfile
import jakarta.enterprise.context.ApplicationScoped
import jakarta.transaction.Transactional

@ApplicationScoped
@IfBuildProfile(anyOf = ["dev", "test"])
class DatabaseCleanupService(
    private val circuitBreakerRepository: CircuitBreakerRepository,
    private val dlqRepository: DeadLetterQueueRepository,
    private val messageRepository: MessageRepository,
    private val producerRepository: ProducerRepository,
    private val channelLinkRepository: ChannelLinkRepository,
    private val channelRepository: ChannelRepository,
    private val iaCRepository: IaCRepository,
) {
    @Transactional
    fun cleanup() {
        circuitBreakerRepository.deleteAll()
        dlqRepository.deleteAll()
        messageRepository.deleteAll()
        producerRepository.deleteAll()
        channelLinkRepository.deleteAll()
        channelRepository.deleteAll()
        iaCRepository.deleteAll()
    }
}
