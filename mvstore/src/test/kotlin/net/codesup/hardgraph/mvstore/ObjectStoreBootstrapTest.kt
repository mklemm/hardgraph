/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.mvstore

import net.codesup.hardgraph.core.store.ObjectStoreBootstrap
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** Exercises service discovery and file ownership through the public bootstrap API. */
class ObjectStoreBootstrapTest {
    @TempDir lateinit var directory: Path

    data class Note(val text: String)

    @Test
    fun opensAndRestoresWithOnlyTheBackendOnTheClasspath() {
        val path = directory.resolve("notes.mv")
        val note = Note("from the service provider")
        val id = ObjectStoreBootstrap.open(path) { referenceClass<Note>() }.use { store ->
            store.session().use { session -> session.put(note).also { session.commit() } }
        }
        ObjectStoreBootstrap.open(path).use { store ->
            store.session().use { session -> assertEquals(note, session.get(id, Note::class)) }
        }
    }

    @Test
    fun opensWithProviderOptionsAndModelRegistrations() {
        val path = directory.resolve("configured.mv")
        val options = mapOf("pageSplitSizeBytes" to "4096", "forceOnCommit" to "false")
        val id = ObjectStoreBootstrap.open(path, options) { referenceClass<Note>() }.use { store ->
            store.session().use { session -> session.put(Note("configured")).also { session.commit() } }
        }
        ObjectStoreBootstrap.open(path, mapOf("forceOnCommit" to "true")).use { store ->
            store.session().use { session -> assertEquals(Note("configured"), session.get(id, Note::class)) }
        }
    }

    @Test
    fun rejectsUnknownOrInvalidOptionsBeforeOpeningTheFile() {
        val path = directory.resolve("invalid.mv")
        for ((key, value) in listOf("forceCommit" to "false", "forceOnCommit" to "no",
                "pageSplitSizeBytes" to "0", "pageSplitSizeBytes" to "4KiB")) {
            val error = assertFailsWith<IllegalArgumentException> {
                ObjectStoreBootstrap.open(path, mapOf(key to value)).use { }
            }
            kotlin.test.assertContains(error.message.orEmpty(), key)
            assertFalse(Files.exists(path))
        }
    }

    @Test
    fun failedRegistrationReleasesTheFile() {
        val path = directory.resolve("retry.mv")
        val cause = assertFailsWith<IllegalArgumentException> {
            ObjectStoreBootstrap.open(path) { throw IllegalArgumentException("registration failed") }
        }
        assertEquals("registration failed", cause.message)
        ObjectStoreBootstrap.open(path).use { store -> store.session().use { it.commit() } }
    }
}
