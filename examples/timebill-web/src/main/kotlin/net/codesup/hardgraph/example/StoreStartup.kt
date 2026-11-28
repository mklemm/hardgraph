/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.example

import jakarta.annotation.PostConstruct
import jakarta.annotation.PreDestroy
import jakarta.ejb.*

/** Owns the example store for the lifetime of the EJB application. */
@Singleton
@Startup
@LocalBean
@Lock(LockType.READ)
open class StoreStartup : TimebillStoreAccess() {
    @PostConstruct
    @TransactionAttribute(TransactionAttributeType.NOT_SUPPORTED)
    open fun start() = openStore()

    @PreDestroy
    open fun stop() = closeStore()
}
