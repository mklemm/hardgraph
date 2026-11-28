/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.example.ktor

import net.codesup.hardgraph.core.SessionAccess
import net.codesup.hardgraph.core.store.IndexKey
import net.codesup.hardgraph.example.TimebillBrowserStore
import net.codesup.hardgraph.example.sampleWorkspace
import java.nio.file.Path

/** Owns the standalone browser store and commits each successful workspace operation. */
internal class LocalTimebillStore(path: Path) : TimebillBrowserStore(), AutoCloseable {
    init {
        openStore(path)
        try {
            transaction {
                if (lookupIndex("workspaces", IndexKey.text("all")).isEmpty())
                    repeat(3) { put(sampleWorkspace()) }
            }
        } catch (failure: Throwable) {
            close()
            throw failure
        }
    }

    fun <T> transaction(operation: SessionAccess.() -> T): T = objectStore().session().invoke(operation)

    override fun close() = closeStore()
}
