/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.example

import jakarta.annotation.PostConstruct
import jakarta.ejb.DependsOn
import jakarta.ejb.Singleton
import jakarta.ejb.Startup
import jakarta.ejb.TransactionAttribute
import jakarta.ejb.TransactionAttributeType
import jakarta.inject.Inject
import net.codesup.hardgraph.core.store.IndexKey
import net.codesup.hardgraph.jta.JtaSession

/** Seeds an empty workspace index in one container-owned transaction after the store is ready. */
@Singleton
@Startup
@DependsOn("StoreStartup")
open class SampleDataStartup {
    @field:Inject private lateinit var session: JtaSession

    @PostConstruct
    @TransactionAttribute(TransactionAttributeType.REQUIRED)
    open fun seed() {
        if (session.lookupIndex("workspaces", IndexKey.text("all")).isEmpty())
            repeat(3) { session.put(sampleWorkspace()) }
    }
}
