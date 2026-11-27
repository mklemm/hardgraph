/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.maintenance

import net.codesup.hardgraph.mvstore.MVStoreByteStore
import net.codesup.hardgraph.timebill.model.Task
import net.codesup.hardgraph.timebill.model.Timesheet
import net.codesup.hardgraph.timebill.timebillStore
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/** Renders measured Timesheet and Task examples from a copy of the migrated Timebill fixture. */
fun main(args: Array<String>) {
    val file = Files.createTempFile("timesheet-revision-", ".mv")
    try {
        Files.copy(Path.of(args[0]), file, StandardCopyOption.REPLACE_EXISTING)
        MVStoreByteStore(file).use { bytes ->
            val store = bytes.timebillStore()
            val registry = store.classRegistry
            val layout = registry.layoutFor(Timesheet::class)
            bytes.session().use { raw ->
                store.session().use { typed ->
                    val candidates = raw.queryBytes { type, _, _ -> type.typeId.objectId == layout.id.objectId }
                        .sortedWith(compareBy({ it.second.bytes.size }, { it.first }))
                    val (id, record) = candidates.firstOrNull { (id, _) ->
                        typed.get(id, Timesheet::class).days.any { it.remark.isNotEmpty() }
                    }
                    ?: candidates.firstOrNull { (id, _) -> typed.get(id, Timesheet::class).days.isNotEmpty() }
                    ?: candidates.first()
                    Files.writeString(Path.of(args[1]), ClassLayoutDiagram(registry).render(id, raw, includeHeader = true))
                    val sheet = typed.get(id, Timesheet::class)
                    println("Payload ${record.bytes.size} bytes; ${sheet.baselines.size} baselines; ${sheet.days.size} days; " +
                        "remark lengths in UTF-8 bytes: ${sheet.days.map { it.remark.encodeToByteArray().size }}")
                    val taskLayout = registry.layoutFor(Task::class)
                    val taskId = raw.queryBytes { type, _, _ -> type.typeId.objectId == taskLayout.id.objectId }
                        .sortedWith(compareBy({ it.second.bytes.size }, { it.first }))
                        .first { (id, _) ->
                            val task = typed.get(id, Task::class)
                            task.description.isNotEmpty() && task.stringLengths().distinct().size == 3
                        }.first
                    Files.writeString(Path.of(args[2]), ClassLayoutDiagram(registry).render(taskId, raw, includeHeader = true))
                    println("Task key, description and unit lengths in UTF-8 bytes: " +
                        typed.get(taskId, Task::class).stringLengths())
                }
            }
        }
    } finally {
        Files.deleteIfExists(file)
    }
}

private fun Task.stringLengths() = listOf(key, description, unit).map { it.encodeToByteArray().size }
