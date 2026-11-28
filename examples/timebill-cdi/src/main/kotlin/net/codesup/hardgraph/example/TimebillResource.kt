/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.example

import jakarta.enterprise.context.RequestScoped
import jakarta.transaction.Transactional
import jakarta.inject.Inject
import jakarta.ws.rs.Path
import jakarta.ws.rs.Produces
import jakarta.ws.rs.core.MediaType
import net.codesup.hardgraph.jta.JtaSession

/** Serves the Timebill browser with a container-managed transaction for each REST call. */
@RequestScoped
@Transactional
@Path("/")
@Produces(MediaType.APPLICATION_JSON)
open class TimebillResource : TimebillEndpoints() {
    @field:Inject protected override lateinit var session: JtaSession
    @field:Inject protected override lateinit var startup: StoreStartup
}
