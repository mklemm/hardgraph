/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.store

import java.nio.file.Path
import java.time.*
import kotlin.test.*
import net.codesup.hardgraph.objectio.meta.TypeRef
import net.codesup.hardgraph.objectio.meta.persistent.PayloadEncoding
import net.codesup.hardgraph.objectio.meta.persistent.readPayload
import net.codesup.hardgraph.objectio.meta.persistent.readStructuralPayload
import net.codesup.hardgraph.objectio.store.objectStore
import net.codesup.hardgraph.objectio.store.readSchema
import org.junit.jupiter.api.io.TempDir

/** Verifies the published java.time descriptors against records produced by the specialized scalar writers. */
class TimeScalarLayoutTest {
    @TempDir lateinit var directory: Path

    @Test
    fun readsTimeComponentsFromPersistedDescriptors() {
        val path = directory.resolve("time.mv")
        val instant = Instant.ofEpochSecond(-15L, 3456)
        val zone = ZoneId.of("Europe/Berlin")
        val instantFields = listOf<Any>(-15L, 3456)
        val cases = listOf(
            Duration.ofSeconds(-23L, 789) to listOf<Any>(-23L, 789),
            instant to instantFields,
            LocalDate.of(-44, 3, 15) to listOf<Any>(-44, 3.toByte(), 15.toByte()),
            zone to zone.id,
            instant.atZone(zone) to listOf(instantFields, zone.id),
            instant.atZone(ZoneOffset.ofTotalSeconds(1234)) to listOf(instantFields, "+00:20:34"),
            Year.of(-44) to -44,
            YearMonth.of(-44, 12) to listOf<Any>(-44, 12.toByte()),
            MonthDay.of(2, 29) to listOf(2.toByte(), 29.toByte()),
            Period.of(-1, 2, 30) to listOf(-1, 2, 30),
        )
        val ids = MVStoreByteStore(path).use { bytes ->
            val store = bytes.objectStore()
            store.session().use { session ->
                cases.map { (value, _) ->
                    // Bind the public ZoneId codec even when the JDK supplies a private implementation.
                    val type = if (value is ZoneId) ZoneId::class else value::class
                    val layout = store.classRegistry.layoutFor(type)
                    session.put(value, TypeRef<Any>(layout.id, false, layout.kind))
                }.also { session.commit() }
            }
        }
        MVStoreByteStore(path).use { bytes ->
            val schema = bytes.readSchema()
            bytes.session().use { rows ->
                for ((id, case) in ids.zip(cases)) {
                    val (value, expected) = case
                    val row = rows.load(id)
                    assertIs<PayloadEncoding.DescribedCodec>(schema.layout(row.type.typeId)?.layout?.payloadEncoding)
                    assertEquals(expected, schema.readStructuralPayload(row), value.toString())
                    assertEquals(value, schema.readPayload(row))
                }
            }
            val registry = bytes.objectStore().classRegistry
            for (type in listOf(LocalTime::class, ZoneOffset::class, LocalDateTime::class, OffsetTime::class, OffsetDateTime::class)) {
                assertIs<PayloadEncoding.Codec>(registry.layoutFor(type).payloadEncoding)
            }
        }
    }
}
