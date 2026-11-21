package net.codesup.hardgraph.objectio.serializers

import net.codesup.hardgraph.objectio.IdentityStrategy
import net.codesup.hardgraph.objectio.buffer.OpenReference
import net.codesup.hardgraph.objectio.meta.ClassRegistryBuilder
import net.codesup.hardgraph.objectio.store.ObjectStore
import net.codesup.hardgraph.objectio.stream.StreamDataSource
import java.io.ByteArrayInputStream
import java.util.IdentityHashMap
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals

class SerializerContextTest {
    @Test
    fun storesAnOpenPropertyUsingItsRuntimeSerializer() {
        val ids = IdentityHashMap<Any, UUID>()
        val registry = ClassRegistryBuilder(object : IdentityStrategy {
            override fun getId(any: Any): UUID = ids.getOrPut(any) { UUID.randomUUID() }
        }).addClass(Holder::class).addClass(Leaf::class).build()
        val records = mutableMapOf<UUID, ByteArray>()
        val builder = SerializerContextBuilder(registry)
        val holderLayout = registry.classesByClass.getValue(Holder::class)
        val leafLayout = registry.classesByClass.getValue(Leaf::class)
        builder.getOrCreateSerializer(holderLayout)
        builder.getOrCreateSerializer(leafLayout)
        val context = builder.build(object : ObjectStore {
            override fun store(id: UUID, value: ByteArray) {
                records[id] = value
            }

            override fun get(id: UUID): ByteArray = records.getValue(id)
        })

        val leaf: Base = Leaf(UInt.MAX_VALUE)
        val holderId = context.store(Holder(leaf))
        val leafId = ids.getValue(leaf)
        val anyId = registry.classesByClass.getValue(Any::class).id
        StreamDataSource(ByteArrayInputStream(records.getValue(holderId))).use {
            assertEquals(anyId, it.getUuid())
            assertEquals(OpenReference(leafLayout.id, leafId), it.getOpenReference())
        }
        StreamDataSource(ByteArrayInputStream(records.getValue(leafId))).use {
            assertEquals(registry.classesByClass.getValue(Middle::class).id, it.getUuid())
            assertEquals(registry.classesByClass.getValue(Base::class).id, it.getUuid())
            assertEquals(anyId, it.getUuid())
            assertEquals(UInt.MAX_VALUE, it.getNullableUInt())
        }
    }

    open class Base
    open class Middle : Base()
    class Leaf(val number: UInt?) : Middle()
    class Holder(val value: Base)
}
