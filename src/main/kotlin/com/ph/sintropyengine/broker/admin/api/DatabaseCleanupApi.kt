package com.ph.sintropyengine.broker.admin.api

import com.ph.sintropyengine.broker.admin.service.DatabaseCleanupService
import io.quarkus.arc.profile.IfBuildProfile
import jakarta.ws.rs.DELETE
import jakarta.ws.rs.Path
import jakarta.ws.rs.core.Response

@Path("/admin/database")
@IfBuildProfile(anyOf = ["dev", "test"])
class DatabaseCleanupApi(
    private val databaseCleanupService: DatabaseCleanupService,
) {
    @DELETE
    fun cleanup(): Response {
        databaseCleanupService.cleanup()
        return Response.noContent().build()
    }
}
