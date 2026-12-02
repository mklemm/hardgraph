/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.example.rest

import net.codesup.hardgraph.core.store.ObjectStoreBootstrap
import net.codesup.hardgraph.core.store.VersionId
import java.math.BigDecimal
import org.junit.jupiter.api.io.TempDir
import java.io.IOException
import java.net.ServerSocket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.TimeUnit
import kotlin.io.path.readText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HardgraphHttpTest {
    @Test
    fun servesRevisionsLinksSchemaAndIndexes(@TempDir directory: Path) {
        val port = ServerSocket(0).use { it.localPort }
        val api = URI("http://127.0.0.1:$port/notes/api/")
        val log = directory.resolve("payara.log")
        // Two revisions of the same unindexed decimal history use different revisions of one class layout.
        val path = directory.resolve("timebill.mv")
        val decimalHistory = VersionId(java.util.UUID.randomUUID())
        val decimals = listOf(false, true).map { final ->
            ObjectStoreBootstrap.open(path) { valueClasses(BigDecimal::class) { finalInline(final) } }.use { store ->
                val id = if (final) decimalHistory.next() else decimalHistory
                store.session().use { session ->
                    session.put(id, BigDecimal("12.34"))
                    session.commit()
                }
                store.classRegistry.layoutFor(BigDecimal::class).id to id
            }
        }
        assertEquals(2, decimals.map { it.first }.distinct().size)
        val server = ProcessBuilder(
            Path.of(System.getProperty("java.home"), "bin", "java").toString(),
            "-Dhardgraph.file=$path", "-jar", System.getProperty("payara.jar"),
            "--nocluster", "--rootdir", directory.resolve("server").toString(), "--port", port.toString(),
            "--contextroot", "/notes", "--deploy", System.getProperty("example.war")
        ).redirectErrorStream(true).redirectOutput(log.toFile()).start()
        try {
            HttpClient.newHttpClient().use { client ->
                fun call(path: String, verb: String = "GET", json: String? = null, accept: String = "application/json"): HttpResponse<String> {
                    val builder = HttpRequest.newBuilder(api.resolve(path)).timeout(Duration.ofSeconds(15)).header("Accept", accept)
                    if (json != null) builder.header("Content-Type", "application/json").method(verb, HttpRequest.BodyPublishers.ofString(json))
                    return client.send(builder.build(), HttpResponse.BodyHandlers.ofString())
                }
                val deadline = System.nanoTime() + Duration.ofSeconds(90).toNanos()
                while (true) {
                    try {
                        if (call("indices/title/empty").statusCode() == 200) break
                    } catch (_: IOException) {
                        // The HTTP listener starts after deployment.
                    }
                    check(server.isAlive && System.nanoTime() < deadline) { log.readText().takeLast(12000) }
                    Thread.sleep(250)
                }

                fun note(title: String, citation: String = "null", follow: String = "null") =
                    """{"type":"${Note::class.java.name}","value":{"title":"$title","citation":$citation,"follow":$follow}}"""
                fun created(path: String, verb: String, body: String): String {
                    val result = call(path, verb, body)
                    assertEquals(201, result.statusCode(), result.body() + log.readText().takeLast(4000))
                    return result.headers().firstValue("Location").get()
                }

                fun browse(path: String): List<Pair<String, String>> {
                    val response = call(path, accept = "text/html")
                    assertEquals(200, response.statusCode(), response.body())
                    val page = javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder()
                        .parse(response.body().byteInputStream())
                    val anchors = page.getElementsByTagName("a")
                    return (0 until anchors.length).map {
                        val anchor = anchors.item(it) as org.w3c.dom.Element
                        anchor.textContent to anchor.getAttribute("href")
                    }
                }
                val overview = browse("")
                val schemaLink = overview.single { it.first == Note::class.java.name }.second
                assertTrue("Class layout legend" in call(schemaLink, accept = "text/html").body())
                val schemaObjects = overview.filter { it.first == "Stored objects" }.map { it.second }
                assertTrue("No objects stored with this layout revision." in call("$schemaLink/objects", accept = "text/html").body())
                for ((layoutId, objectId) in decimals) {
                    val list = schemaObjects.single { it.endsWith("/${layoutId.objectId}/${layoutId.revisionId}/objects") }
                    val revisionLinks = browse(list).map { it.second }.filter { it.startsWith(api.resolve("objects/").toString()) }
                    assertEquals(listOf(api.resolve("objects/${objectId.objectId}/${objectId.revisionId}").toString()), revisionLinks)
                    assertTrue("Stored revision diagram" in call(revisionLinks.single(), accept = "text/html").body())
                }
                assertEquals(404, call("meta/${decimalHistory.objectId}/${decimalHistory.revisionId}/objects", accept = "text/html").statusCode())
                fun stylesheet(path: String): String {
                    val response = call(path, accept = "text/html")
                    assertEquals(200, response.statusCode())
                    val doc = javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder()
                        .parse(response.body().byteInputStream())
                    val links = doc.getElementsByTagName("link")
                    val css = (0 until links.length).map { links.item(it) as org.w3c.dom.Element }
                        .single { it.getAttribute("rel") == "stylesheet" }
                    return api.resolve(path).resolve(css.getAttribute("href")).toString()
                }
                val css = stylesheet("")
                assertEquals(api.resolve("assets/browser.css").toString(), css)
                assertEquals(css, stylesheet(schemaLink))
                val asset = call(css, accept = "text/css")
                assertEquals(200, asset.statusCode())
                assertTrue(asset.headers().firstValue("Content-Type").get().startsWith("text/css"))
                assertTrue(".catalog" in asset.body())
                val titleIndex = overview.single { it.first == "title" }.second
                assertTrue("No keys in this index." in call(titleIndex, accept = "text/html").body())

                val original = created("objects", "POST", note("first"))
                val history = original.substringBeforeLast('/')
                val link = """{"href":"$original"}"""
                val parent = created("objects", "POST", note("quotes<&", link, """{"href":"$history"}"""))
                val next = created(history, "POST", note("second"))
                assertTrue(call(history).body().contains(next))
                assertEquals(css, stylesheet(original))
                val old = call(original)
                assertTrue(old.body().contains("first"), old.body())
                val parentRead = call(parent)
                assertTrue(parentRead.body().contains(link), parentRead.body())
                assertTrue(parentRead.body().contains("""{"href":"$history"}"""))
                for (format in listOf("application/xml", "text/html")) {
                    val result = call(parent, accept = format)
                    assertEquals(200, result.statusCode())
                    assertTrue(result.headers().firstValue("Content-Type").get().startsWith(format))
                    assertTrue(result.body().contains("href=\"$original\""))
                    assertTrue(result.body().contains("quotes&lt;&amp;"))
                    javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder()
                        .parse(result.body().byteInputStream())
                }
                val otherParent = created("objects", "POST", note("quotes<&"))
                val emptyTitle = created("objects", "POST", note(""))
                val keys = browse(titleIndex).toMap()
                val matches = browse(keys.getValue("quotes<&")).map { it.second }
                assertTrue(parent in matches && otherParent in matches)
                val diagram = call(matches.first { it == parent }, accept = "text/html")
                assertTrue("Stored revision diagram" in diagram.body())
                assertTrue(emptyTitle in browse(keys.getValue("(empty key)")).map { it.second })
                assertEquals(404, call("?index=missing", accept = "text/html").statusCode())
                assertEquals(400, call("?index=title&key=!", accept = "text/html").statusCode())
                val headerURL = "$parent?includeHeader=true"
                for ((path, withHeader) in listOf(parent to false, parent.substringBeforeLast('/') to false,
                    headerURL to true, parent.substringBeforeLast('/') + "?includeHeader=true" to true)) {
                    val response = call(path, accept = "text/html")
                    assertEquals(200, response.statusCode())
                    val page = javax.xml.parsers.DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
                        .newDocumentBuilder().parse(response.body().byteInputStream())
                    val svg = page.getElementsByTagNameNS("http://www.w3.org/2000/svg", "svg").item(0)
                    val svgAnchors = page.getElementsByTagNameNS("http://www.w3.org/2000/svg", "a")
                    assertEquals(setOf(original, history), (0 until svgAnchors.length).map {
                        (svgAnchors.item(it) as org.w3c.dom.Element).getAttribute("href")
                    }.toSet())
                    assertTrue(svg.textContent.contains("revision " + parent.substringAfterLast('/')))
                    assertEquals(withHeader, "Record header ·" in response.body())
                    assertTrue("byte-offset-ruler" in response.body())
                    val anchors = page.getElementsByTagNameNS(null, "a")
                    val links = (0 until anchors.length).map { anchors.item(it) as org.w3c.dom.Element }
                    assertTrue(links.any { it.getAttribute("href") == original }) // hard citation
                    assertTrue(links.any { it.getAttribute("href") == history }) // soft follow
                    val toggle = links.single { it.textContent.contains("binary record header") }
                    assertEquals(if (withHeader) parent else headerURL, toggle.getAttribute("href"))
                }
                assertEquals(parentRead.body(), call(headerURL).body())
                val layout = Regex("""/meta/[a-f0-9-]+/[a-f0-9-]+""").find(old.body())!!.value.removePrefix("/")
                assertTrue(call(layout).body().contains(Note::class.java.name))
                assertEquals(call(layout).body(), call(layout.substringBeforeLast('/')).body())
                for (path in listOf(layout, layout.substringBeforeLast('/'))) {
                    val html = call(path, accept = "text/html")
                    assertEquals(200, html.statusCode())
                    assertTrue(html.headers().firstValue("Content-Type").get().startsWith("text/html"))
                    for (label in listOf("<svg", "Class layout legend", Note::class.java.name, "Hard reference", "Soft reference"))
                        assertTrue(label in html.body(), label)
                    assertTrue("href=\"" + api.resolve(layout) + "\"" in html.body())
                    val xml = call(path, accept = "application/xml")
                    assertEquals(200, xml.statusCode())
                    assertTrue("propertyLayouts" in xml.body())
                }
                assertTrue(call("indices/title/first").body().contains(original))
                assertTrue(call("indices/title/c2Vjb25k?encoding=base64url").body().contains(next))
                val fixed = "objects/${java.util.UUID.randomUUID()}/01900000-0000-7000-8000-000000000001"
                assertEquals(400, call(fixed, "PUT", note("bad", """{"href":"https://example.org/objects/a/b"}""")).statusCode())
                assertEquals(400, call(fixed, "PUT", note("bad", """{"href":"$fixed"}""")).statusCode())
                assertEquals(404, call(fixed).statusCode())
                created(fixed, "PUT", note("fixed"))
                assertEquals(409, call(fixed, "PUT", note("changed")).statusCode())
                assertEquals(406, call(parent, accept = "image/png").statusCode())
                assertEquals(400, call("objects/invalid").statusCode())
                assertEquals(400, call("$history/00000000-0000-4000-8000-000000000000").statusCode())
                assertTrue(call("indices/title/bad").body().contains("[]"))
                assertEquals(404, call("indices/missing/key").statusCode())
            }
        } finally {
            server.destroy()
            if (!server.waitFor(10, TimeUnit.SECONDS)) server.destroyForcibly().waitFor()
        }
    }
}
