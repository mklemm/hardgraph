/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */
package net.codesup.hardgraph.example.rest

import jakarta.annotation.PreDestroy
import jakarta.ws.rs.ext.ContextResolver
import jakarta.ws.rs.ext.Provider
import net.codesup.hardgraph.core.meta.ProviderId
import net.codesup.hardgraph.core.store.*
import java.nio.file.Path

/** Owns the notes store for the lifetime of this web application. */
@Provider
class NotesProvider : ContextResolver<ObjectStore> {
    private val store = ObjectStoreBootstrap.open(Path.of(System.getProperty("hardgraph.file", "notes.mv"))) {
        referenceClass<Note> { property(Note::follow) { softReference() } }
        indexProvider(ProviderId("note-title"), Note::class, ProviderId("utf8")) { listOf(IndexKey.text(it.title)) }
    }

    init {
        try {
            store.publishSchema()
            if (store.byteStore.session().use { tx -> tx.indexes().none { it.name == "title" } })
                store.createIndex("title", ProviderId("note-title"))
        } catch (failure: Throwable) {
            store.close()
            throw failure
        }
    }

    override fun getContext(type: Class<*>): ObjectStore = store

    /** Releases the store file on undeploy. */
    @PreDestroy fun close() = store.close()
}
