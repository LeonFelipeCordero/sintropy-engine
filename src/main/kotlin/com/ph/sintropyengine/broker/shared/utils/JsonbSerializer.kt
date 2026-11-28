package com.ph.sintropyengine.broker.shared.utils

import org.jooq.JSONB
import tools.jackson.core.JsonGenerator
import tools.jackson.core.JsonParser
import tools.jackson.databind.DeserializationContext
import tools.jackson.databind.SerializationContext
import tools.jackson.databind.ValueDeserializer
import tools.jackson.databind.ValueSerializer

class JsonbSerializer : ValueSerializer<JSONB>() {
    override fun serialize(
        value: JSONB,
        gen: JsonGenerator,
        context: SerializationContext,
    ) {
        gen.writeString(value.data())
    }
}

class JsonbDeserializer : ValueDeserializer<JSONB>() {
    override fun deserialize(
        p: JsonParser,
        ctxt: DeserializationContext,
    ): JSONB = JSONB.valueOf(p.text)
}
