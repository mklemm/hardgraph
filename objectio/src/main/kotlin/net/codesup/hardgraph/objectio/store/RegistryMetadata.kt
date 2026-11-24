package net.codesup.hardgraph.objectio.store

import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.DataSource
import net.codesup.hardgraph.objectio.buffer.ByteBufferDataSource
import net.codesup.hardgraph.objectio.meta.ClassLayoutVersion
import net.codesup.hardgraph.objectio.meta.StoredClassLayout
import net.codesup.hardgraph.objectio.meta.StoredClassRegistry
import net.codesup.hardgraph.objectio.meta.StoredPropertyLayout
import net.codesup.hardgraph.objectio.meta.TypeKind
import net.codesup.hardgraph.objectio.stream.StreamDataSink
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.UUID

/** The registry record must be readable before application codecs or layout IDs are known. */
internal object RegistryMetadata {
    private val id = UUID.nameUUIDFromBytes("Stored Class Registry V1.0".encodeToByteArray())
    private val type = StoredType(UUID.nameUUIDFromBytes("hardgraph.registry-metadata.v1".encodeToByteArray()))

    fun load(session: ByteStoreSession): StoredClassRegistry {
        val record = try {
            session.load(id)
        } catch (_: NoSuchElementException) {
            return StoredClassRegistry(emptyList())
        }
        require(record.type == type) { "Unsupported registry metadata type ${record.type}" }

        val buffer = ByteBuffer.wrap(record.bytes)
        val layouts = ByteBufferDataSource(buffer).readList {
            val id = getUuid()
            val className = getString()
            val properties = readList {
                StoredPropertyLayout(getString(), getTypeRef(), nullable { getTypeRef() }, nullable { getTypeRef() })
            }
            ClassLayoutVersion(id, StoredClassLayout(className, properties))
        }
        require(!buffer.hasRemaining()) { "Unexpected trailing bytes in registry metadata" }
        return StoredClassRegistry(layouts)
    }

    fun mergeAndStore(session: ByteStoreSession, registry: StoredClassRegistry) {
        val layouts = load(session).classLayouts.associateByTo(linkedMapOf()) { it.layout.className }
        for (version in registry.classLayouts) {
            val className = version.layout.className
            val committed = layouts[className]
            check(committed == null || committed.id == version.id) {
                "Layout ID for $className changed since the registry was opened"
            }
            layouts[className] = version
        }
        store(session, StoredClassRegistry(layouts.values.toList()))
    }

    private fun store(session: ByteStoreSession, registry: StoredClassRegistry) {
        val output = ByteArrayOutputStream()
        StreamDataSink(output).use { sink ->
            sink.putInt(registry.classLayouts.size)
            for ((id, layout) in registry.classLayouts) {
                sink.putUuid(id)
                sink.putString(layout.className)
                sink.putInt(layout.propertyLayouts.size)
                for (property in layout.propertyLayouts) {
                    sink.putString(property.name)
                    sink.putTypeRef(property.type)
                    sink.nullable(property.elementType) { putTypeRef(it) }
                    sink.nullable(property.mapKeyType) { putTypeRef(it) }
                }
            }
        }
        session.store(id, type, output.toByteArray())
    }

    private fun <T> DataSource.readList(read: DataSource.() -> T): List<T> {
        val size = getInt()
        require(size >= 0) { "Negative registry metadata list size: $size" }
        return buildList { repeat(size) { add(read()) } }
    }

    private fun DataSink.putTypeRef(ref: StoredTypeRef) {
        putUuid(ref.typeId)
        putBoolean(ref.isNullable)
        putString(ref.kind.name)
    }

    private fun DataSource.getTypeRef() = StoredTypeRef(getUuid(), getBoolean(), TypeKind.valueOf(getString()))
}
