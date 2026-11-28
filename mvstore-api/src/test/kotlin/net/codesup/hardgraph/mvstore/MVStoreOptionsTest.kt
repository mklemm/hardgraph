/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.mvstore

import net.codesup.hardgraph.core.store.ByteStoreOptions
import net.codesup.hardgraph.core.store.ObjectStoreBootstrap
import net.codesup.hardgraph.core.store.SchemaPublicationMode
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.*

/** Exercises the public bootstrap with the MVStore implementation only on the test runtime classpath. */
class MVStoreOptionsTest {
    @TempDir lateinit var directory: Path

    data class Note(val text: String)

    @Test
    fun opensWithTypedOptionsAndTheModelDsl() {
        val path = directory.resolve("notes.mv")
        val options = MVStoreOptions(pageSplitSizeBytes = 4096, forceOnCommit = false)
        val id = ObjectStoreBootstrap.open(path, options, SchemaPublicationMode.Explicit) {
            referenceClass<Note>()
        }.use { store ->
            store.publishSchema()
            store.session().use { session -> session.put(Note("typed")).also { session.commit() } }
        }
        ObjectStoreBootstrap.open(path, MVStoreOptions()).use { store ->
            store.session().use { session -> assertEquals(Note("typed"), session.get(id, Note::class)) }
        }
    }

    @Test
    fun discoversAnotherProvidersOptionsThroughTheSameBootstrap() {
        val options = RedirectingTestFactory.Options(directory.resolve("redirected.mv"))
        val requested = directory.resolve("requested.mv")
        ObjectStoreBootstrap.open(requested, options) { referenceClass<Note>() }.use { it.publishSchema() }
        assertTrue(Files.exists(options.destination))
        assertFalse(Files.exists(requested))
    }

    @Test
    fun reportsAnUnrecognizedOptionsTypeBeforeOpeningAFile() {
        class Unhandled : ByteStoreOptions
        val path = directory.resolve("missing.mv")
        val error = assertFailsWith<IllegalStateException> { ObjectStoreBootstrap.open(path, Unhandled()) }
        assertContains(error.message.orEmpty(), Unhandled::class.java.name)
        assertFalse(Files.exists(path))
    }

    @Test
    fun rejectsNonpositivePageSizes() {
        assertFailsWith<IllegalArgumentException> { MVStoreOptions(pageSplitSizeBytes = 0) }
    }
}
