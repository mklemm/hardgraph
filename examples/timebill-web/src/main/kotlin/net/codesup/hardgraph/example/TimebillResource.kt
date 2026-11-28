/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.example

import jakarta.ejb.*
import jakarta.inject.Inject
import jakarta.json.Json
import jakarta.ws.rs.*
import jakarta.ws.rs.core.MediaType
import net.codesup.hardgraph.core.store.*
import net.codesup.hardgraph.jta.JtaSession
import net.codesup.hardgraph.timebill.model.Workspace
import java.util.HexFormat
import java.util.UUID

/** Container-managed transactions cover each workspace read or graph write in this REST resource. */
@Stateless
@LocalBean
@TransactionAttribute(TransactionAttributeType.REQUIRED)
@Path("/")
@Produces(MediaType.APPLICATION_JSON)
open class TimebillResource {
    @field:Inject private lateinit var session: JtaSession
    @field:EJB private lateinit var startup: StoreStartup

    @GET @Path("overview")
    open fun overview() = startup.statistics().let { stats ->
        val indexes = Json.createArrayBuilder()
        for ((name, count) in stats.indexKeyCounts.toSortedMap()) {
            indexes.add(Json.createObjectBuilder().add("name", name).add("keys", count))
        }
        Json.createObjectBuilder()
            .add("classLayoutHistories", stats.classLayoutHistories)
            .add("classLayoutRevisions", stats.classLayoutRevisions)
            .add("pinnedObjects", stats.pinnedObjects)
            .add("unpinnedObjects", stats.unpinnedObjects)
            .add("maxObjectRevisions", stats.maxObjectRevisions)
            .add("maxClassLayoutRevisions", stats.maxClassLayoutRevisions)
            .add("indexes", indexes)
            .build()
    }

    @GET @Path("index-keys")
    open fun indexKeys(@QueryParam("index") name: String?) = Json.createArrayBuilder().apply {
        for (key in startup.indexKeys(name ?: throw BadRequestException("Missing index name")) ?: throw NotFoundException()) {
            add(HexFormat.of().formatHex(key.toByteArray()))
        }
    }.build()

    @GET @Path("index-revisions")
    open fun indexRevisions(@QueryParam("index") name: String?, @QueryParam("key") hex: String?) =
        Json.createArrayBuilder().apply {
            val key = try { IndexKey.bytes(HexFormat.of().parseHex(requireNotNull(hex))) }
                      catch (_: IllegalArgumentException) { throw BadRequestException("Expected a hexadecimal key") }
            for (id in startup.indexedRevisions(name ?: throw BadRequestException("Missing index name"), key) ?: throw NotFoundException()) {
                add(Json.createObjectBuilder().add("history", id.objectId.toString()).add("revision", id.revisionId.toString()))
            }
        }.build()

    @GET @Path("layouts")
    open fun layouts() = revisionList(startup.layouts())

    @GET @Path("objects")
    open fun objects() = revisionList(startup.objects())

    private fun revisionList(rows: Map<VersionId, String>) = Json.createArrayBuilder().apply {
        for ((id, name) in rows.entries.sortedWith(compareBy({ it.value }, { it.key }))) {
            add(Json.createObjectBuilder().add("name", name).add("history", id.objectId.toString()).add("revision", id.revisionId.toString()))
        }
    }.build()

    @GET @Path("layouts/{history}/{revision}") @Produces("image/svg+xml")
    open fun diagram(@PathParam("history") history: String, @PathParam("revision") revision: String): String {
        return startup.diagram(versionId(history, revision)) ?: throw NotFoundException()
    }

    @GET @Path("objects/{history}/{revision}") @Produces("image/svg+xml")
    open fun objectDiagram(@PathParam("history") history: String, @PathParam("revision") revision: String,
                           @QueryParam("includeHeader") @DefaultValue("false") includeHeader: Boolean): String =
        startup.objectDiagram(versionId(history, revision), includeHeader) ?: throw NotFoundException()

    private fun versionId(history: String, revision: String) =
        try { VersionId(UUID.fromString(history), UUID.fromString(revision)) }
        catch (_: IllegalArgumentException) { throw BadRequestException("Invalid revision ID") }

    @GET @Path("workspaces")
    open fun workspaces() = Json.createArrayBuilder().apply {
        for (id in session.lookupIndex("workspaces", IndexKey.text("all"))) {
            val workspace = session.get(id, Workspace::class)
            add(Json.createObjectBuilder().add("name", workspace.name).add("tasks", workspace.tasks.size))
        }
    }.build()

    @POST @Path("workspaces")
    open fun addWorkspace() = session.put(sampleWorkspace()).let {
        Json.createObjectBuilder().add("revision", it.revisionId.toString()).build()
    }
}
