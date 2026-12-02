/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */
package net.codesup.hardgraph.example.rest

import jakarta.ws.rs.ApplicationPath
import jakarta.ws.rs.core.Application
import net.codesup.hardgraph.web.HardgraphResource

/** Deploys the reusable resource and this application's store at /api. */
@ApplicationPath("/api")
class NotesApplication : Application() {
    override fun getClasses(): Set<Class<*>> = setOf(HardgraphResource::class.java, NotesProvider::class.java)
}
