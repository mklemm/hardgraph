/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.example.ktor

import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.cio.*
import io.ktor.server.engine.*
import io.ktor.server.http.content.*
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.response.*
import io.ktor.server.routing.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import net.codesup.hardgraph.core.store.IndexKey
import net.codesup.hardgraph.core.store.VersionId
import net.codesup.hardgraph.example.sampleWorkspace
import net.codesup.hardgraph.timebill.model.Workspace
import java.nio.file.Path
import java.util.HexFormat
import java.util.UUID

/** Starts the standalone Timebill schema and object browser. */
fun main() {
    val port = System.getProperty("http.port", "8080").toInt()
    embeddedServer(CIO, port = port) {
        timebillBrowser(Path.of(System.getProperty("hardgraph.file", "timebill-demo.mv")))
    }.start(wait = true)
}

internal fun Application.timebillBrowser(path: Path) {
    val store = LocalTimebillStore(path)
    monitor.subscribe(ApplicationStopped) { store.close() }
    routing {
        staticResources("/", "browser")
        route("/api") { browserRoutes(store) }
    }
}

private fun Route.browserRoutes(store: LocalTimebillStore) {
    get("overview") {
        call.json {
            val stats = store.statistics()
            buildJsonObject {
                put("classLayoutHistories", stats.classLayoutHistories)
                put("classLayoutRevisions", stats.classLayoutRevisions)
                put("pinnedObjects", stats.pinnedObjects)
                put("unpinnedObjects", stats.unpinnedObjects)
                put("maxObjectRevisions", stats.maxObjectRevisions)
                put("maxClassLayoutRevisions", stats.maxClassLayoutRevisions)
                putJsonArray("indexes") {
                    for ((name, count) in stats.indexKeyCounts.toSortedMap()) addJsonObject {
                        put("name", name)
                        put("keys", count)
                    }
                }
            }
        }
    }
    get("index-keys") {
        val index = call.requiredQuery("index")
        call.json { store.indexKeys(index)?.let { keys ->
            buildJsonArray { keys.forEach { add(HexFormat.of().formatHex(it.toByteArray())) } }
        } }
    }
    get("index-revisions") {
        val index = call.requiredQuery("index")
        val hex = call.requiredQuery("key")
        val key = try { IndexKey.bytes(HexFormat.of().parseHex(hex)) }
                  catch (e: IllegalArgumentException) { throw BadRequestException("Expected a hexadecimal key", e) }
        call.json { store.indexedRevisions(index, key)?.let { ids ->
            buildJsonArray { ids.forEach { addJsonObject { revision(it) } } }
        } }
    }
    get("layouts") { call.json { revisionList(store.layouts()) } }
    get("objects") { call.json { revisionList(store.objects()) } }
    get("layouts/{history}/{revision}") {
        val id = call.versionId()
        call.svg { store.diagram(id) }
    }
    get("objects/{history}/{revision}") {
        val id = call.versionId()
        val header = call.request.queryParameters["includeHeader"].toBoolean()
        call.svg { store.objectDiagram(id, header) }
    }
    get("workspaces") {
        call.json {
            store.transaction {
                buildJsonArray {
                    for (id in lookupIndex("workspaces", IndexKey.text("all"))) {
                        val workspace = get(id, Workspace::class)
                        addJsonObject {
                            put("name", workspace.name)
                            put("tasks", workspace.tasks.size)
                        }
                    }
                }
            }
        }
    }
    post("workspaces") {
        call.json {
            val id = store.transaction { put(sampleWorkspace()) }
            buildJsonObject { put("revision", id.revisionId.toString()) }
        }
    }
}

private fun ApplicationCall.requiredQuery(name: String): String =
    request.queryParameters[name] ?: throw BadRequestException("Missing $name")

private fun ApplicationCall.versionId(): VersionId = try {
    VersionId(UUID.fromString(parameters["history"]), UUID.fromString(parameters["revision"]))
} catch (e: IllegalArgumentException) {
    throw BadRequestException("Invalid revision ID", e)
}

private fun JsonObjectBuilder.revision(id: VersionId) {
    put("history", id.objectId.toString())
    put("revision", id.revisionId.toString())
}

private fun revisionList(rows: Map<VersionId, String>) = buildJsonArray {
    for ((id, name) in rows.entries.sortedWith(compareBy({ it.value }, { it.key }))) addJsonObject {
        put("name", name)
        revision(id)
    }
}

private suspend fun ApplicationCall.json(load: () -> JsonElement?) {
    val body = withContext(Dispatchers.IO) { load()?.toString() }
    if (body == null) respond(HttpStatusCode.NotFound) else respondText(body, ContentType.Application.Json)
}

private suspend fun ApplicationCall.svg(render: () -> String?) {
    val svg = withContext(Dispatchers.IO) { render() }
    if (svg == null) respond(HttpStatusCode.NotFound) else respondText(svg, ContentType.Image.SVG)
}
