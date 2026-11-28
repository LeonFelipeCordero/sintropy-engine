package com.ph.sintropyengine

import io.quarkus.test.junit.QuarkusTestProfile

class TestWithFullReplicationProfile : QuarkusTestProfile {
    override fun getConfigOverrides(): MutableMap<String, String> =
        mutableMapOf(
            "quarkus.http.test-port" to "0",
            "syen.feature-flags.with-full-replication" to "true",
        )
}
