package com.ph.sintropyengine.broker.producer.repository

import com.ph.sintropyengine.broker.producer.model.Producer
import com.ph.sintropyengine.jooq.generated.Tables
import jakarta.enterprise.context.ApplicationScoped
import org.jooq.DSLContext
import java.util.UUID

@ApplicationScoped
class ProducerRepository(
    private val context: DSLContext,
) {
    fun save(producer: Producer): Producer =
        context
            .insertInto(
                Tables.PRODUCERS,
                Tables.PRODUCERS.NAME,
            ).values(producer.name)
            .returning()
            .fetchOne(::toProducer)
            ?: throw IllegalStateException("Something went wrong creating a new Producer")

    fun findById(id: UUID): Producer? =
        context
            .selectFrom(Tables.PRODUCERS)
            .where(Tables.PRODUCERS.PRODUCER_ID.eq(id))
            .fetchOne(::toProducer)

    fun findByIds(ids: Set<UUID>): Map<UUID, Producer> =
        context
            .selectFrom(Tables.PRODUCERS)
            .where(Tables.PRODUCERS.PRODUCER_ID.`in`(ids))
            .fetch(::toProducer)
            .associateBy { it.producerId!! }

    fun findByName(name: String): Producer? =
        context
            .selectFrom(Tables.PRODUCERS)
            .where(Tables.PRODUCERS.NAME.eq(name))
            .fetchOne(::toProducer)

    fun findAll(): List<Producer> =
        context
            .selectFrom(Tables.PRODUCERS)
            .fetch(::toProducer)

    fun delete(id: UUID) =
        context
            .deleteFrom(Tables.PRODUCERS)
            .where(Tables.PRODUCERS.PRODUCER_ID.eq(id))
            .execute()

    fun deleteByName(name: String) =
        context
            .deleteFrom(Tables.PRODUCERS)
            .where(Tables.PRODUCERS.NAME.eq(name))
            .execute()

    fun deleteAll() = context.deleteFrom(Tables.PRODUCERS).execute()

    private fun toProducer(record: org.jooq.Record): Producer =
        Producer(
            producerId = record.get(Tables.PRODUCERS.PRODUCER_ID),
            name = record.get(Tables.PRODUCERS.NAME)!!,
        )
}
