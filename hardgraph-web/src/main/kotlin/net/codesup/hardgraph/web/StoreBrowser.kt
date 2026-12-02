/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */
package net.codesup.hardgraph.web

import jakarta.ws.rs.BadRequestException
import jakarta.ws.rs.NotFoundException
import jakarta.ws.rs.core.UriBuilder
import kotlinx.html.*
import net.codesup.hardgraph.core.meta.persistent.StoredClassLayout
import net.codesup.hardgraph.core.store.*
import java.net.URI
import java.util.Base64

/** Read-only HTML navigation over published layouts and exact index matches in one store transaction. */
internal class StoreBrowser(private val root: URI) {
    fun page(tx: ByteStoreSession, index: String?, key: String?): String {
        if (key != null && index == null) throw BadRequestException("Select an index before a key")
        val indexes = tx.indexes()
        if (index != null && indexes.none { it.name == index }) throw NotFoundException()
        return BrowserPage(root).render(index ?: "Store overview") {
            if (index == null) {
                overview(tx, indexes)
            } else {
                nav {
                    a(href = root.toASCIIString()) { +"Store overview" }
                    if (key != null) {
                        +" / "
                        a(href = browse(index)) { +index }
                    }
                }
                h1 { +"Index · $index" }
                if (key == null) keys(tx, index) else matches(tx, index, key)
            }
        }
    }

    fun layoutObjects(tx: ByteStoreSession, id: VersionId): String {
        val layout = tx.readSchema().layout(id) ?: throw NotFoundException()
        return BrowserPage(root).render("Stored objects · ${layout.layout.className}") {
            nav {
                a(href = root.toASCIIString()) { +"Store overview" }
                +" / "
                a(href = revisionUrl("meta", id)) { +"Schema diagram" }
            }
            h1 { +"Stored objects · ${layout.layout.className}" }
            p { +"Layout revision ${id.revisionId}" }
            revisions(tx.revisionIdsByLayout(id), "No objects stored with this layout revision.")
        }
    }

    private fun FlowContent.overview(tx: ByteStoreSession, indexes: List<IndexDefinition>) {
        h1 { +"Store overview" }
        div("catalog") {
            section {
                h2 { +"Indexes" }
                if (indexes.isEmpty()) p { +"No indexes." }
                else ul { for (entry in indexes.sortedBy { it.name }) li {
                    a(href = browse(entry.name)) { +entry.name }
                } }
            }
            section {
                h2 { +"ClassLayouts" }
                val layouts = tx.readSchema().classLayouts.sortedWith(
                    compareBy<StoredClassLayout>({ it.layout.className }, { it.id.objectId }).thenByDescending { it.id })
                if (layouts.isEmpty()) p { +"No published ClassLayouts." }
                else ul("layouts") { for (layout in layouts) li {
                    a(href = revisionUrl("meta", layout.id)) { +layout.layout.className }
                    code { +layout.id.revisionId.toString() }
                    a(classes = "action", href = revisionUrl("meta", layout.id) + "/objects") { +"Stored objects" }
                } }
            }
        }
    }

    private fun FlowContent.keys(tx: ByteStoreSession, index: String) {
        h2 { +"Keys" }
        val keys = tx.indexKeys(index)
        if (keys.isEmpty()) p { +"No keys in this index." }
        else ul { for (entry in keys) li {
            val bytes = entry.toByteArray()
            val encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
            a(href = browse(index, encoded)) { +label(bytes, encoded) }
        } }
    }

    private fun FlowContent.matches(tx: ByteStoreSession, index: String, key: String) {
        val bytes = try { Base64.getUrlDecoder().decode(key) }
            catch (_: IllegalArgumentException) { throw BadRequestException("Invalid base64url key") }
        h2 { +"Revisions for ${label(bytes, key)}" }
        revisions(tx.lookupIndex(index, IndexKey.bytes(bytes)), "No matching revisions.")
    }

    private fun FlowContent.revisions(ids: List<VersionId>, emptyMessage: String) {
        if (ids.isEmpty()) p { +emptyMessage }
        else ul { for (id in ids) li {
            a(href = revisionUrl("objects", id)) { +"${id.objectId} / ${id.revisionId}" }
        } }
    }

    private fun revisionUrl(path: String, id: VersionId) = UriBuilder.fromUri(root)
        .segment(path, id.objectId.toString(), id.revisionId.toString()).build().toASCIIString()

    private fun browse(index: String, key: String? = null): String = UriBuilder.fromUri(root)
        .queryParam("index", "{name}").apply { if (key != null) queryParam("key", key) }
        .build(index).toASCIIString()

    private fun label(bytes: ByteArray, encoded: String): String {
        if (bytes.isEmpty()) return "(empty key)"
        val text = bytes.decodeToString()
        return if (text.isNotBlank() && text.encodeToByteArray().contentEquals(bytes) && text.none { it.isISOControl() }) text
            else "Base64url · $encoded"
    }
}
