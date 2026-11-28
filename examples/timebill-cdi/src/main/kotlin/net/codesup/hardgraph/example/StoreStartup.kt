/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.example

import jakarta.annotation.PostConstruct
import jakarta.annotation.PreDestroy
import jakarta.enterprise.context.ApplicationScoped
import jakarta.enterprise.inject.Produces
import net.codesup.hardgraph.jta.JtaSession

/** Owns the store and supplies a facade that enlists in the caller's JTA transaction. */
@ApplicationScoped
open class StoreStartup : TimebillStoreAccess() {
    @PostConstruct
    open fun start() = openStore()

    @Produces
    open fun transactionalSession(): JtaSession = session()

    @PreDestroy
    open fun stop() = closeStore()
}
