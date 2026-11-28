/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.example

import net.codesup.hardgraph.core.store.VersionId
import net.codesup.hardgraph.timebill.model.*
import java.math.BigDecimal
import java.net.URI
import java.util.UUID
import kotlin.random.Random

internal fun sampleWorkspace(): Workspace {
    val id = VersionId(UUID.randomUUID())
    val name = listOf("Alder", "Maple", "Cedar", "Birch").random() + " Studio " + id.objectId.toString().take(4)
    val url = URI("https://example.invalid/")
    val seller = InvoiceSeller(VersionId(UUID.randomUUID()), id.objectId, 1, name, name, url, url, url,
        "", "", "10 Sample Street", "10115", "Berlin", "DE", "", "", "", "", "billing@example.invalid",
        "", "", "", "", "", "Net 30", 30)
    val tasks = listOf("Consulting", "Design", "Review").map { description ->
        val source = UUID.randomUUID()
        Task(VersionId(source), source, description.take(3).uppercase(), description, "hour",
            BigDecimal.valueOf(Random.nextLong(65, 151)), id)
    }
    return Workspace(id, id.objectId, name, "studio-" + id.objectId, "", "", seller, arrayListOf(), tasks, arrayListOf())
}
