/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.example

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

class WorkspaceRollbackTest {
    @Test
    fun rollsBackWorkspaceAndIndexEntry(@TempDir directory: Path) {
        val port = ServerSocket(0).use { it.localPort }
        val api = URI("http://127.0.0.1:$port/api/")
        val log = directory.resolve("payara.log")
        val server = ProcessBuilder(
            Path.of(System.getProperty("java.home"), "bin", "java").toString(),
            "-Dhardgraph.file=${directory.resolve("timebill.mv")}", "-jar", System.getProperty("payara.jar"),
            "--nocluster", "--rootdir", directory.resolve("server").toString(), "--port", port.toString(),
            "--contextroot", "/", "--deploy", System.getProperty("rollback.war")
        ).redirectErrorStream(true).redirectOutput(log.toFile()).start()
        try {
            HttpClient.newHttpClient().use { client ->
                fun request(path: String, post: Boolean = false): HttpResponse<String> {
                    val builder = HttpRequest.newBuilder(api.resolve(path)).timeout(Duration.ofSeconds(10))
                    if (post) builder.POST(HttpRequest.BodyPublishers.noBody())
                    return client.send(builder.build(), HttpResponse.BodyHandlers.ofString())
                }

                val deadline = System.nanoTime() + Duration.ofSeconds(90).toNanos()
                while (true) {
                    try {
                        if (request("workspaces").statusCode() == 200) break
                    } catch (_: IOException) {
                        // Payara may not have opened its HTTP listener yet.
                    }
                    check(server.isAlive && System.nanoTime() < deadline) { log.readText().takeLast(8000) }
                    Thread.sleep(250)
                }

                val lazy = request("rollback-test/lazy")
                assertEquals(200, lazy.statusCode(), log.readText().takeLast(8000))
                assertEquals("tasks=3 tasksDeferred=true sellerDeferred=true", lazy.body())
                val failure = request("rollback-test", post = true)
                assertEquals(409, failure.statusCode(), log.readText().takeLast(8000))
                val verification = request("rollback-test/${failure.body()}")
                assertEquals(200, verification.statusCode())
                assertEquals("stored=false indexed=false", verification.body())
            }
        } finally {
            server.destroy()
            if (!server.waitFor(10, TimeUnit.SECONDS)) server.destroyForcibly().waitFor()
        }
    }
}
