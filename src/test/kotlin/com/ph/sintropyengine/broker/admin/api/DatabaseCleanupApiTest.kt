package com.ph.sintropyengine.broker.admin.api

import com.ph.sintropyengine.Fixtures
import com.ph.sintropyengine.IntegrationTestBase
import com.ph.sintropyengine.broker.channel.model.ConsumptionType.FIFO
import com.ph.sintropyengine.jooq.generated.Tables
import io.quarkus.test.junit.QuarkusTest
import io.restassured.RestAssured.given
import jakarta.inject.Inject
import org.assertj.core.api.Assertions.assertThat
import org.jooq.DSLContext
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.util.UUID

@QuarkusTest
class DatabaseCleanupApiTest : IntegrationTestBase() {
    @Inject
    private lateinit var context: DSLContext

    @BeforeEach
    fun setUp() {
        clean()
        iaCRepository.deleteAll()
    }

    @Test
    fun `DELETE database clears all application data and allows reuse`() {
        // Given data in every application table.
        val (channel, producer) = createChannelWithProducer(FIFO)
        val target = createStandardQueueChannel()
        createChannelLink(channel, target)
        publishMessage(channel, producer)
        dlqRepository.save(
            Fixtures.createMessagePreStore(channel.name, producer.name, channel.routingKeys.first()),
            channel.channelId!!,
            producer.producerId!!,
        )
        iaCRepository.save(UUID.randomUUID().toString(), "test-hash")

        val tables = listOf(
            Tables.CHANNEL_CIRCUIT_BREAKERS,
            Tables.DEAD_LETTER_QUEUE,
            Tables.MESSAGES,
            Tables.MESSAGE_LOG,
            Tables.PRODUCERS,
            Tables.CHANNEL_LINKS,
            Tables.ROUTING_KEYS,
            Tables.QUEUES,
            Tables.CHANNELS,
            Tables.IAC_FILES,
        )
        tables.forEach { assertThat(context.fetchCount(it)).describedAs(it.name).isPositive() }

        // When cleanup is requested, then every application table is empty.
        given().`when`().delete("/admin/database").then().statusCode(204)
        tables.forEach { assertThat(context.fetchCount(it)).describedAs(it.name).isZero() }

        // Cleanup is safe to repeat and preserves a usable schema.
        given().`when`().delete("/admin/database").then().statusCode(204)
        val message = publishMessage()
        assertThat(messageRepository.findById(message.messageId)).isNotNull()
    }
}
