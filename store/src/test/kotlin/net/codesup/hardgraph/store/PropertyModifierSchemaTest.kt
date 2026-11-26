/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.store

import net.codesup.hardgraph.objectio.codecs.ObjectBuilderFactory
import net.codesup.hardgraph.objectio.codecs.impl.ValueConstructorObjectBuilderStrategy
import net.codesup.hardgraph.objectio.store.objectStore
import net.codesup.hardgraph.objectio.store.readSchema
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.reflect.KVisibility
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Checks that a reopened schema retains visibility and mutability for the properties selected by
 * its builder.
 */
class PropertyModifierSchemaTest {
    @TempDir lateinit var directory: Path

    class Settings(
        val title: String,
        private var secret: String,
        internal val group: String,
        protected var enabled: Boolean,
        val omitted: Int,
    ) {
        var revision = 0
            private set
    }

    @Test
    fun readsModifiersOfBuilderSelectedPropertiesAfterReopen() {
        val path = directory.resolve("property-modifiers.mv")
        MVStoreByteStore(path).use { bytes ->
            bytes.objectStore {
                referenceClass<Settings> {
                    val base = ValueConstructorObjectBuilderStrategy().factory(Settings::class)
                    setObjectBuilderFactory(object : ObjectBuilderFactory<Settings> by base {
                        override fun resolveProperties() =
                            base.resolveProperties().filter { it.name != "omitted" }.toSet() + Settings::revision
                    })
                }
            }.publishSchema()
        }
        val schema = MVStoreByteStore(path).use { it.readSchema() }
        val fields = requireNotNull(schema.latest(Settings::class.java.name)).layout.propertyLayouts
        assertEquals(mapOf(
            "title" to (KVisibility.PUBLIC to false),
            "secret" to (KVisibility.PRIVATE to true),
            "group" to (KVisibility.INTERNAL to false),
            "enabled" to (KVisibility.PROTECTED to true),
            "revision" to (KVisibility.PUBLIC to true),
        ), fields.associate { it.name to (it.visibility to it.isVar) })
    }
}
