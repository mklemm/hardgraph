/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.example.rollback

import jakarta.enterprise.context.RequestScoped
import jakarta.inject.Inject
import jakarta.transaction.Transactional
import jakarta.transaction.UserTransaction
import jakarta.ws.rs.*
import jakarta.ws.rs.core.MediaType
import jakarta.ws.rs.core.Response
import net.codesup.hardgraph.core.store.IndexKey
import net.codesup.hardgraph.core.store.VersionId
import net.codesup.hardgraph.example.sampleWorkspace
import net.codesup.hardgraph.jta.JtaSession
import net.codesup.hardgraph.timebill.model.Workspace
import java.util.UUID

/** Exposes a deliberately failing transaction only in the integration-test deployment. */
@RequestScoped
@Transactional
@Path("rollback-test")
@Produces(MediaType.TEXT_PLAIN)
open class WorkspaceRollbackResource {
    @field:Inject private lateinit var session: JtaSession

    @field:Inject private lateinit var transaction: UserTransaction

    @GET @Path("lazy")
    @Transactional(Transactional.TxType.NOT_SUPPORTED)
    open fun checkLazyReads(): String {
        transaction.begin()
        val workspace = try {
            val id = session.lookupIndex("workspaces", IndexKey.text("all")).first()
            session.get(id, Workspace::class)
        } finally {
            transaction.rollback()
        }
        val tasksDeferred = runCatching { workspace.tasks.first() }.exceptionOrNull() is IllegalStateException
        val sellerDeferred = runCatching { workspace.invoiceSeller }.exceptionOrNull() is IllegalStateException
        return "tasks=${workspace.tasks.size} tasksDeferred=$tasksDeferred sellerDeferred=$sellerDeferred"
    }

    @POST
    open fun writeAndFail(): String {
        val id = session.put(sampleWorkspace())
        check(session.isPinned(id))
        check(id in session.lookupIndex("workspaces", IndexKey.text("all")))
        // Carry the exact revision back to the test as the exception crosses the CDI interceptor.
        throw WebApplicationException(Response.status(409).entity("${id.objectId}/${id.revisionId}").build())
    }

    @GET @Path("{history}/{revision}")
    open fun inspect(@PathParam("history") history: UUID, @PathParam("revision") revision: UUID): String {
        val id = VersionId(history, revision)
        val indexed = id in session.lookupIndex("workspaces", IndexKey.text("all"))
        val stored = try {
            session.isPinned(id) // Both pinned and unpinned revisions exist.
            true
        } catch (_: NoSuchElementException) {
            false
        }
        return "stored=$stored indexed=$indexed"
    }
}
