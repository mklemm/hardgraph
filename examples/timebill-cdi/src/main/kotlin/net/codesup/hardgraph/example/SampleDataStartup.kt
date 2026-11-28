/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.example

import jakarta.enterprise.context.ApplicationScoped
import jakarta.enterprise.context.Initialized
import jakarta.enterprise.event.Observes
import jakarta.inject.Inject
import jakarta.transaction.Transactional
import net.codesup.hardgraph.core.store.IndexKey
import net.codesup.hardgraph.jta.JtaSession

/** Seeds the store in a JTA transaction when CDI initializes the application context. */
@ApplicationScoped
open class SampleDataStartup {
    @field:Inject private lateinit var session: JtaSession

    @Transactional
    open fun seed(@Observes @Initialized(ApplicationScoped::class) event: Any) {
        if (session.lookupIndex("workspaces", IndexKey.text("all")).isEmpty())
            repeat(3) { session.put(sampleWorkspace()) }
    }
}
