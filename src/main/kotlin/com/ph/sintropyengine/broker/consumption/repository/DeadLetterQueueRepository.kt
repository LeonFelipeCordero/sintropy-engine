package com.ph.sintropyengine.broker.consumption.repository

import com.ph.sintropyengine.broker.consumption.model.DeadLetterMessage
import com.ph.sintropyengine.broker.consumption.model.MessagePreStore
import com.ph.sintropyengine.jooq.generated.Tables.DEAD_LETTER_QUEUE
import jakarta.enterprise.context.ApplicationScoped
import org.jooq.DSLContext
import org.jooq.JSONB
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

@ApplicationScoped
class DeadLetterQueueRepository(
    private val context: DSLContext,
) {
    fun findById(dlqEntryId: UUID): DeadLetterMessage? =
        context
            .selectFrom(DEAD_LETTER_QUEUE)
            .where(DEAD_LETTER_QUEUE.DLQ_ENTRY_ID.eq(dlqEntryId))
            .fetchOne(::toDeadLetterMessage)

    fun findByMessageId(messageId: UUID): DeadLetterMessage? =
        context
            .selectFrom(DEAD_LETTER_QUEUE)
            .where(DEAD_LETTER_QUEUE.MESSAGE_ID.eq(messageId))
            .orderBy(DEAD_LETTER_QUEUE.FAILED_AT.desc())
            .fetchOne(::toDeadLetterMessage)

    fun findByChannelIdAndRoutingKey(
        channelId: UUID,
        routingKey: String,
        pageSize: Int = 100,
        page: Int = 0,
    ): List<DeadLetterMessage> =
        context
            .selectFrom(DEAD_LETTER_QUEUE)
            .where(DEAD_LETTER_QUEUE.CHANNEL_ID.eq(channelId))
            .and(DEAD_LETTER_QUEUE.ROUTING_KEY.eq(routingKey))
            .orderBy(DEAD_LETTER_QUEUE.FAILED_AT.desc())
            .limit(pageSize)
            .offset(page * pageSize)
            .fetch(::toDeadLetterMessage)

    fun findAllByChannelIdAndRoutingKey(
        channelId: UUID,
        routingKey: String,
    ): List<DeadLetterMessage> =
        context
            .selectFrom(DEAD_LETTER_QUEUE)
            .where(DEAD_LETTER_QUEUE.CHANNEL_ID.eq(channelId))
            .and(DEAD_LETTER_QUEUE.ROUTING_KEY.eq(routingKey))
            .orderBy(DEAD_LETTER_QUEUE.TIMESTAMP)
            .fetch(::toDeadLetterMessage)

    fun delete(dlqEntryId: UUID) {
        context
            .deleteFrom(DEAD_LETTER_QUEUE)
            .where(DEAD_LETTER_QUEUE.DLQ_ENTRY_ID.eq(dlqEntryId))
            .execute()
    }

    fun deleteByIds(dlqEntryIds: List<UUID>) {
        context
            .deleteFrom(DEAD_LETTER_QUEUE)
            .where(DEAD_LETTER_QUEUE.DLQ_ENTRY_ID.`in`(dlqEntryIds))
            .execute()
    }

    fun deleteByChannelIdAndRoutingKey(
        channelId: UUID,
        routingKey: String,
    ) {
        context
            .deleteFrom(DEAD_LETTER_QUEUE)
            .where(DEAD_LETTER_QUEUE.CHANNEL_ID.eq(channelId))
            .and(DEAD_LETTER_QUEUE.ROUTING_KEY.eq(routingKey))
            .execute()
    }

    fun findAll(): List<DeadLetterMessage> =
        context
            .selectFrom(DEAD_LETTER_QUEUE)
            .fetch(::toDeadLetterMessage)

    fun deleteAll() {
        context.deleteFrom(DEAD_LETTER_QUEUE).execute()
    }

    fun save(
        message: MessagePreStore,
        channelId: UUID,
        producerId: UUID,
    ): DeadLetterMessage =
        context
            .insertInto(
                DEAD_LETTER_QUEUE,
                DEAD_LETTER_QUEUE.CHANNEL_ID,
                DEAD_LETTER_QUEUE.PRODUCER_ID,
                DEAD_LETTER_QUEUE.ROUTING_KEY,
                DEAD_LETTER_QUEUE.MESSAGE,
                DEAD_LETTER_QUEUE.HEADERS,
                DEAD_LETTER_QUEUE.ORIGIN_MESSAGE_ID,
                DEAD_LETTER_QUEUE.DELIVERED_TIMES,
            ).values(
                channelId,
                producerId,
                message.routingKey,
                JSONB.jsonb(message.message),
                JSONB.jsonb(message.headers),
                message.originMessageId,
                0,
            ).returning()
            .fetchOne(::toDeadLetterMessage)
            ?: throw IllegalStateException("Failed to save message to DLQ")

    private fun toDeadLetterMessage(record: org.jooq.Record): DeadLetterMessage =
        DeadLetterMessage(
            dlqEntryId = record.get(DEAD_LETTER_QUEUE.DLQ_ENTRY_ID)!!,
            messageId = record.get(DEAD_LETTER_QUEUE.MESSAGE_ID)!!,
            timestamp = record.get(DEAD_LETTER_QUEUE.TIMESTAMP)!!.utc()!!,
            channelId = record.get(DEAD_LETTER_QUEUE.CHANNEL_ID)!!,
            producerId = record.get(DEAD_LETTER_QUEUE.PRODUCER_ID)!!,
            routingKey = record.get(DEAD_LETTER_QUEUE.ROUTING_KEY)!!,
            message = record.get(DEAD_LETTER_QUEUE.MESSAGE)!!,
            headers = record.get(DEAD_LETTER_QUEUE.HEADERS)!!,
            originMessageId = record.get(DEAD_LETTER_QUEUE.ORIGIN_MESSAGE_ID),
            deliveredTimes = record.get(DEAD_LETTER_QUEUE.DELIVERED_TIMES)!!,
            failedAt = record.get(DEAD_LETTER_QUEUE.FAILED_AT)!!.utc()!!,
            createdAt = record.get(DEAD_LETTER_QUEUE.CREATED_AT).utc(),
            updatedAt = record.get(DEAD_LETTER_QUEUE.UPDATED_AT).utc(),
        )

    private fun OffsetDateTime?.utc(): OffsetDateTime? = this?.withOffsetSameInstant(ZoneOffset.UTC)
}
