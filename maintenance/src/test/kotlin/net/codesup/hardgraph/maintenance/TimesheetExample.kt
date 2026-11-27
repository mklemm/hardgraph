/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.maintenance

import net.codesup.hardgraph.mvstore.MVStoreByteStore
import net.codesup.hardgraph.timebill.model.Timesheet
import net.codesup.hardgraph.timebill.timebillStore
import java.nio.file.Files
import java.nio.file.Path

/** Renders the registered fixture model without reading the development database. */
fun main(args: Array<String>) {
    val file = Files.createTempFile("timesheet-diagram-", ".mv")
    try {
        MVStoreByteStore(file).use { bytes ->
            val registry = bytes.timebillStore().classRegistry
            val diagram = ClassLayoutDiagram(registry)
            val layout = registry.layoutFor(Timesheet::class)
            Files.writeString(Path.of(args[0]), diagram.render(layout))
            Files.writeString(Path.of(args[1]), diagram.renderHtml(layout, maxDepth = 2))
        }
    } finally {
        Files.deleteIfExists(file)
    }
}
