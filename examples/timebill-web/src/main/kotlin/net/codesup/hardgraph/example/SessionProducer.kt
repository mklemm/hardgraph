/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.example

import jakarta.ejb.EJB
import jakarta.enterprise.context.Dependent
import jakarta.enterprise.inject.Produces
import net.codesup.hardgraph.jta.JtaSession

/** Supplies a facade that enlists on first access in the calling EJB transaction. */
@Dependent
class SessionProducer {
    @field:EJB private lateinit var startup: StoreStartup
    @Produces fun session(): JtaSession = startup.session()
}
