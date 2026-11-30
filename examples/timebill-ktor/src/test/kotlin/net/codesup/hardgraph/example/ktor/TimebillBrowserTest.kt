/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.example.ktor

import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.server.testing.*
import kotlinx.serialization.json.*
import net.codesup.hardgraph.core.store.IndexKey
import net.codesup.hardgraph.example.sampleWorkspace
import net.codesup.hardgraph.timebill.model.Workspace
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.test.*

class TimebillBrowserTest {
    @Test
    fun browseAndReopen(@TempDir directory: Path) {
        val file = directory.resolve("browser.mv")
        testApplication {
            application { timebillBrowser(file) }
            suspend fun rows(path: String) = Json.parseToJsonElement(client.get("/api/$path").bodyAsText()).jsonArray
            assertContains(client.get("/").bodyAsText(), "Timebill")
            assertEquals(3, rows("workspaces").size)
            val created = Json.parseToJsonElement(client.post("/api/workspaces").bodyAsText()).jsonObject
            assertEquals(4, rows("workspaces").size)
            val stats = Json.parseToJsonElement(client.get("/api/overview").bodyAsText()).jsonObject
            assertEquals("workspaces", stats.getValue("indexes").jsonArray.single().jsonObject["name"]?.jsonPrimitive?.content)
            val key = rows("index-keys?index=workspaces").single().jsonPrimitive.content
            val matches = rows("index-revisions?index=workspaces&key=$key")
            val added = matches.single { it.jsonObject["revision"] == created["revision"] }.jsonObject
            fun path(row: JsonObject) = listOf("history", "revision").joinToString("/") { row.getValue(it).jsonPrimitive.content }
            assertTrue(rows("objects").any { path(it.jsonObject) == path(added) })
            val id = path(added)
            val payload = client.get("/api/objects/$id").bodyAsText()
            assertContains(payload, "<svg")
            val withHeader = client.get("/api/objects/$id?includeHeader=true").bodyAsText()
            assertContains(withHeader, "<svg")
            assertNotEquals(payload, withHeader)
            val schema = rows("layouts").first { it.jsonObject.getValue("name").jsonPrimitive.content.endsWith(".Timesheet") }
            assertContains(client.get("/api/layouts/${path(schema.jsonObject)}").bodyAsText(), "<svg")
            assertEquals(HttpStatusCode.BadRequest, client.get("/api/objects/invalid/id").status)
            assertEquals(HttpStatusCode.NotFound, client.get("/api/index-keys?index=missing").status)
        }
        testApplication {
            application { timebillBrowser(file) }
            val workspaces = Json.parseToJsonElement(client.get("/api/workspaces").bodyAsText()).jsonArray
            assertEquals(4, workspaces.size)
        }
    }

    @Test
    fun workspaceListCountsTasksWithoutLoadingThem(@TempDir directory: Path) {
        LocalTimebillStore(directory.resolve("lazy.mv")).use { store ->
            val workspace = store.transaction {
                val id = lookupIndex("workspaces", IndexKey.text("all")).first()
                get(id, Workspace::class)
            }
            assertEquals(3, workspace.tasks.size)
            assertFailsWith<IllegalStateException> { workspace.tasks.first() }
            assertFailsWith<IllegalStateException> { workspace.invoiceSeller }
        }
    }

    @Test
    fun failedWriteRollsBackWorkspaceAndIndex(@TempDir directory: Path) {
        LocalTimebillStore(directory.resolve("browser.mv")).use { store ->
            val workspace = sampleWorkspace()
            val key = IndexKey.text("all")
            assertFailsWith<IllegalStateException> {
                store.transaction {
                    put(workspace)
                    assertContains(lookupIndex("workspaces", key), workspace.id)
                    error("Abort workspace creation")
                }
            }
            store.transaction {
                assertNull(find(workspace.id, Workspace::class))
                assertFalse(workspace.id in lookupIndex("workspaces", key))
            }
        }
    }
}
