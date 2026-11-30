/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.codecs

import java.util.logging.Handler
import java.util.logging.Level
import java.util.logging.LogRecord
import java.util.logging.Logger
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import net.codesup.hardgraph.core.store.objectStore

class StoreLoggingTest {
    @Test
    fun routesLifecycleMetadataRecordAndRollbackEventsThroughSlf4j() {
        val names = listOf("store", "transaction", "metadata", "records")
        val records = mutableListOf<LogRecord>()
        val handler = object : Handler() {
            override fun publish(record: LogRecord) { records.add(record) }
            override fun flush() = Unit
            override fun close() = Unit
        }.apply { level = Level.ALL }
        val loggers = names.map { Logger.getLogger("net.codesup.hardgraph.$it") }
        val levels = loggers.map { it.level }
        try {
            loggers.forEach {
                it.level = Level.ALL
                it.addHandler(handler)
            }
            MemoryStore().objectStore { referenceClass<LazyFixtureTarget>() }.use { store ->
                val id = store.session().use { session ->
                    session.put(LazyFixtureTarget("payload should stay out of logs")).also { session.commit() }
                }
                store.session().use { session ->
                    session.get(id, LazyFixtureTarget::class)
                    assertFailsWith<IllegalStateException> {
                        session.put(id, LazyFixtureTarget("conflicting payload"))
                    }
                    assertFailsWith<IllegalStateException> { session.commit() }
                }
            }
            fun assertLogged(level: Level, message: String) {
                assertTrue(records.any { it.level == level && it.message.startsWith(message) }, "Missing $level $message")
            }
            assertLogged(Level.INFO, "Opened object store")
            assertLogged(Level.INFO, "Closed object store")
            assertLogged(Level.FINE, "Started session")
            assertLogged(Level.FINE, "Committed session")
            assertLogged(Level.FINE, "Registered metadata layout")
            assertLogged(Level.FINE, "Wrote metadata layout")
            assertLogged(Level.FINEST, "Store record")
            assertLogged(Level.FINEST, "Load record")
            assertLogged(Level.SEVERE, "Transaction marked rollback-only")
            assertTrue(records.none { it.message.contains("payload should stay out of logs") })
        } finally {
            loggers.zip(levels).forEach { (logger, level) ->
                logger.removeHandler(handler)
                logger.level = level
            }
        }
    }
}
