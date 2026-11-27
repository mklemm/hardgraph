/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.timebill

import jakarta.persistence.EntityManagerFactory
import jakarta.persistence.Persistence
import net.codesup.hardgraph.mvstore.MVStoreByteStore
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.Path

/** Reads a development snapshot through EclipseLink without changing its data or schema. */
fun openTimebillSnapshot(source: Path): EntityManagerFactory {
    require(Files.isRegularFile(source) && source.fileName.toString().endsWith(".mv.db")) {
        "Expected an existing H2 .mv.db file: $source"
    }
    val path = source.toAbsolutePath().toString().removeSuffix(".mv.db")
    require(';' !in path) { "H2 fixture paths cannot contain a semicolon" }
    val properties = mapOf(
        "jakarta.persistence.jdbc.url" to "jdbc:h2:file:$path;IFEXISTS=TRUE;ACCESS_MODE_DATA=r",
        "jakarta.persistence.jdbc.user" to (System.getenv("TIMEBILL_DB_USER") ?: "sa"),
        "jakarta.persistence.jdbc.password" to (System.getenv("TIMEBILL_DB_PASSWORD") ?: ""),
        "jakarta.persistence.jdbc.driver" to "org.h2.Driver",
    )
    return Persistence.createEntityManagerFactory("timebill-fixture", properties)
}

/** Writes and verifies a new Hardgraph file, returning the number of migrated JPA entities. */
fun migrateTimebill(source: Path, destination: Path): Int {
    require(!Files.exists(destination)) { "Destination already exists: $destination" }
    val records = openTimebillSnapshot(source).use { factory ->
        factory.callInTransaction { TimebillGraph().read(it) }
    }
    val temp = Files.createTempFile(destination.toAbsolutePath().parent, ".timebill-", ".mv")
    try {
        MVStoreByteStore(temp).use { bytes ->
            val store = bytes.timebillStore()
            store.publishSchema()
            store.session().use { session ->
                for (record in records) check(session.put(record) == record.id)
                session.commit()
            }
        }
        MVStoreByteStore(temp).use { bytes ->
            bytes.timebillStore().session().use { session ->
                for (record in records) {
                    check(session.get(record.id, record::class) == record) {
                        "Migrated ${record::class.simpleName} differs at ${record.id}"
                    }
                }
            }
        }
        Files.move(temp, destination)
    } finally {
        Files.deleteIfExists(temp)
    }
    return records.size
}

fun main(args: Array<String>) {
    require(args.size == 2) { "Usage: timebill-fixture <source.mv.db> <new-hardgraph-file>" }
    val count = migrateTimebill(Path(args[0]), Path(args[1]))
    println("Migrated and verified $count Timebill records.")
}
