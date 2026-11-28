/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.test.wildfly

import net.codesup.hardgraph.core.store.VersionId
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.IOException
import java.net.ServerSocket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals

/** Exercises Hardgraph and Artemis as XA participants in a live WildFly server. */
class WildFlyXaTest {
    @TempDir lateinit var base: File
    private val client = HttpClient.newHttpClient()
    private var port = 0

    @Test
    fun graphAndQueueFollowTheSameTransactionOutcome() {
        val home = File(System.getProperty("wildfly.home"))
        home.resolve("standalone/configuration").copyRecursively(base.resolve("configuration"))
        val deployments = base.resolve("deployments").apply { mkdirs() }
        File(System.getProperty("fixture.war")).copyTo(deployments.resolve("probe.war"))
        port = generateSequence { ServerSocket(0).use { it.localPort } }.first { it in 10000..60000 }
        val log = base.resolve("server.log")
        val server = ProcessBuilder("bash", home.resolve("bin/standalone.sh").path, "-c", "standalone-full.xml",
            "-Djboss.server.base.dir=${base.absolutePath}", "-Djboss.socket.binding.port-offset=${port - 8080}")
            .apply {
                environment()["JAVA_HOME"] = System.getProperty("java.home")
                environment()["JBOSS_HOME"] = home.path
                environment()["JAVA_OPTS"] = "-Xmx512m -XX:ActiveProcessorCount=4 -Djava.awt.headless=true"
            }.redirectErrorStream(true).redirectOutput(log).start()
        try {
            val deadline = System.nanoTime() + Duration.ofSeconds(120).toNanos()
            while (server.isAlive && System.nanoTime() < deadline && !deployments.resolve("probe.war.failed").exists()) {
                try {
                    if (call("ready").body() == "ready") break
                } catch (_: IOException) { /* HTTP listener is still starting. */ }
                Thread.sleep(200)
            }
            assertEquals("ready", get("ready"))
            assertEquals("", get("queue"))
            val message = UUID.randomUUID().toString()

            fun checkOutcome(mode: String, trace: String, stored: Boolean, queued: Boolean) {
                val id = VersionId(UUID.randomUUID())
                val query = "history=${id.objectId}&revision=${id.revisionId}"
                val response = call("$mode?$query&message=$message", post = true)
                assertEquals(200, response.statusCode(), response.body())
                assertEquals(trace, response.body(), mode)
                assertEquals(if (stored) message else "absent", get("object?$query"), "$mode graph state")
                assertEquals(if (queued) message else "", get("queue"), "$mode queue state")
            }

            checkOutcome("send", "prepared,commit-2pc", stored = true, queued = true)
            checkOutcome("abort-consume", "delivery,rollback,rolled-back", stored = false, queued = true)
            checkOutcome("consume", "redelivery,prepared,commit-2pc", stored = true, queued = false)
            checkOutcome("veto", "rollback,rolled-back", stored = false, queued = false)
            checkOutcome("reject-prepare", "vote-rollback,rolled-back", stored = false, queued = false)
            checkOutcome("send-jms-first", "prepared,commit-2pc", stored = true, queued = true)
        } catch (failure: Throwable) {
            throw AssertionError("WildFly output\n" + log.readText().takeLast(18000), failure)
        } finally {
            val children = server.descendants().toList()
            children.forEach { it.destroy() }
            server.destroy()
            server.waitFor(10, TimeUnit.SECONDS)
            children.filter { it.isAlive }.forEach { it.destroyForcibly() }
            if (server.isAlive) server.destroyForcibly()
        }
    }

    private fun get(path: String): String = call(path).let {
        assertEquals(200, it.statusCode(), it.body())
        it.body()
    }

    private fun call(path: String, post: Boolean = false): HttpResponse<String> {
        val request = HttpRequest.newBuilder(URI("http://127.0.0.1:$port/probe/xa/$path"))
            .timeout(Duration.ofSeconds(15))
        if (post) request.POST(HttpRequest.BodyPublishers.noBody())
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString())
    }
}
