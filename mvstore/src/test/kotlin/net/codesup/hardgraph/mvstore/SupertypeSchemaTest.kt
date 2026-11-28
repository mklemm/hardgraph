/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.mvstore

import net.codesup.hardgraph.core.meta.persistent.StoredClassLayout
import net.codesup.hardgraph.core.meta.persistent.StoredClassLayoutStructure
import net.codesup.hardgraph.core.meta.persistent.readPayload
import net.codesup.hardgraph.core.codecs.impl.PrimitiveCodecs
import net.codesup.hardgraph.core.meta.*
import net.codesup.hardgraph.core.store.*
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.test.*

/**
 * Verifies stored inheritance edges and decoding of inherited fields through their original
 * schema revisions.
 */
class SupertypeSchemaTest {
    @TempDir lateinit var directory: Path

    interface Root<T> { val payload: T }
    interface Left<T> : Root<T>
    interface Right<T> : Root<T>
    data class Related(val text: String)
    open class Base<T>(override val payload: T, val related: Related) : Left<T>, Right<T>
    open class Middle<T>(payload: ArrayList<T?>, related: Related) : Base<ArrayList<T?>>(payload, related)
    class Leaf(payload: ArrayList<Int?>, related: Related, val label: String) : Middle<Int>(payload, related)

    sealed interface Event
    interface Tagged : Event
    abstract class AbstractEvent
    open class OpenEvent : AbstractEvent(), Tagged
    sealed class ClosedFamily
    class FinalEvent : OpenEvent()
    annotation class Label
    object Marker
    class Owner { companion object }
    enum class State { Ready }
    @JvmInline value class Key(val value: Int)
    @JvmRecord data class Entry(val value: String)

    sealed interface Notice
    sealed class Update : Notice
    data class Changed(val text: String) : Update()
    open class Extension : Notice
    class ExternalExtension : Extension()
    data class Inbox(val notice: Notice, val javaNotice: JavaNotice? = null)

    @Test
    fun publishesNestedSealedFamiliesAndRetainsDecodedRootIdentity() {
        val path = directory.resolve("sealed.mv")
        fun open(bytes: MVStoreByteStore) = bytes.objectStore(SchemaPublicationMode.Explicit) {
            referenceClass<Inbox>()
        }
        MVStoreByteStore(path).use { bytes -> open(bytes).publishSchema() }
        val original = Inbox(Changed("updated"))
        val id = MVStoreByteStore(path).use { bytes ->
            val schema = bytes.readSchema()
            for (type in listOf(Notice::class, Update::class, Changed::class, Extension::class, JavaNotice.Received::class))
                assertNotNull(schema.latest(type.java.name), type.java.name)
            assertNull(schema.latest(ExternalExtension::class.java.name))
            open(bytes).session().use { session -> session.put(original).also { session.commit() } }
        }
        MVStoreByteStore(path).use { bytes ->
            val store = open(bytes)
            val decoded = store.session().use { it.get(id, Inbox::class) }
            assertEquals(original, decoded)
            store.session().use { session ->
                assertEquals(id, session.put(decoded))
                assertNotEquals(id, session.put(original.copy()))
                session.commit()
            }
        }
    }

    @Test
    fun classifiesDeclarationsAndDirectParentsFromAReopenedSchema() {
        val path = directory.resolve("declarations.mv")
        val expected = mapOf(
            Event::class to (ClassKind.Interface to ClassModality.Sealed),
            Tagged::class to (ClassKind.Interface to ClassModality.Abstract),
            AbstractEvent::class to (ClassKind.Class to ClassModality.Abstract),
            OpenEvent::class to (ClassKind.Class to ClassModality.Open),
            ClosedFamily::class to (ClassKind.Class to ClassModality.Sealed),
            FinalEvent::class to (ClassKind.Class to ClassModality.Final),
            State::class to (ClassKind.Enum to ClassModality.Final),
            Marker::class to (ClassKind.Object to ClassModality.Final),
            Owner.Companion::class to (ClassKind.CompanionObject to ClassModality.Final),
            Key::class to (ClassKind.ValueClass to ClassModality.Final),
            Entry::class to (ClassKind.Record to ClassModality.Final),
        )
        MVStoreByteStore(path).use { bytes ->
            val writer = bytes.objectStore {
                referenceClasses(FinalEvent::class, ClosedFamily::class, Label::class, Marker::class,
                    Owner.Companion::class, State::class, Key::class, Entry::class)
            }
            for ((type, declaration) in expected) {
                val runtime = writer.classRegistry.layoutFor(type)
                assertEquals(declaration, runtime.classKind to runtime.modality)
            }
            writer.publishSchema()
        }

        val schema = MVStoreByteStore(path).use { it.readSchema() }
        fun head(type: kotlin.reflect.KClass<*>) = requireNotNull(schema.latest(type.java.name))
        for ((type, declaration) in expected) {
            val historical = head(type).layout
            assertEquals(declaration, historical.classKind to historical.modality)
        }
        assertEquals(ClassKind.Annotation, head(Label::class).layout.classKind)
        assertEquals(TypeRefTarget.Layout(head(AbstractEvent::class).id), schema.superclassOf(head(OpenEvent::class))?.target)
        assertEquals(listOf(TypeRefTarget.Layout(head(Tagged::class).id)), schema.interfacesOf(head(OpenEvent::class)).map { it.target })
        assertNull(schema.superclassOf(head(Tagged::class)))
        assertEquals(listOf(TypeRefTarget.Layout(head(Event::class).id)), schema.interfacesOf(head(Tagged::class)).map { it.target })
        assertTrue(schema.interfacesOf(head(FinalEvent::class)).isEmpty())
    }

    @Test
    fun historicalBindingsRetainTheStoredDeclaration() {
        MVStoreByteStore(directory.resolve("historical-kind.mv")).use { bytes ->
            val old = StoredClassLayout(VersionId(java.util.UUID.randomUUID()), StoredClassLayoutStructure(
                "removed.HistoricalEvent", emptyList(), classKind = ClassKind.Interface, modality = ClassModality.Sealed,
            ), null)
            bytes.objectStore().session(StorePartition.Meta).use { meta -> meta.put(old); meta.commit() }
            val reader = bytes.objectStore(bytes.readSchema()) {
                referenceClass<FinalEvent> { historicName(old.layout.className) }
            }
            val bound = reader.classRegistry.layoutFor(TypeRef<FinalEvent>(old.id, false, TypeKind.ReferenceType))
            assertEquals(ClassKind.Interface, bound.classKind)
            assertEquals(ClassModality.Sealed, bound.modality)
        }
    }

    @Test
    fun readsInheritedFieldsThroughTheirOriginalLayoutRevisions() {
        val path = directory.resolve("supertypes.mv")
        fun write(label: String, soft: Boolean) = MVStoreByteStore(path).use { bytes ->
            val objects = bytes.objectStore(bytes.readSchema()) {
                referenceClass<Leaf>()
                if (soft) referenceClass(Base::class) { property(Base<*>::related) { softReference() } }
            }
            objects.session().use { session ->
                session.put(Leaf(arrayListOf(7, null), Related(label), label)).also { session.commit() }
            }
        }
        val old = write("old", false)
        val current = write("current", true)
        MVStoreByteStore(path).use { bytes ->
            val schema = bytes.readSchema()
            fun head(type: kotlin.reflect.KClass<*>) = requireNotNull(schema.latest(type.java.name))
            val base = head(Base::class)
            val middle = head(Middle::class)
            val leaf = head(Leaf::class)
            assertEquals(setOf("payload", "related"), base.layout.propertyLayouts.map { it.name }.toSet())
            assertTrue(middle.layout.propertyLayouts.isEmpty())
            assertEquals(listOf("label"), leaf.layout.propertyLayouts.map { it.name })
            assertEquals(listOf("payload"), head(Root::class).layout.propertyLayouts.map { it.name })
            assertEquals(setOf(head(Left::class).id, head(Right::class).id, head(Any::class).id),
                base.layout.supertypes.map { (it.target as TypeRefTarget.Layout).id }.toSet())
            val leafParent = leaf.layout.supertypes.single()
            assertEquals(TypeRefTarget.Layout(middle.id), leafParent.target)
            assertEquals(TypeRefTarget.Layout(requireNotNull(PrimitiveCodecs.idFor(Int::class))), leafParent.arguments.single().target)
            assertEquals(TypeRefTarget.Layout(base.id), middle.layout.supertypes.single().target)
            assertEquals(TypeRefTarget.Parameter(0), middle.layout.supertypes.single().arguments.single().arguments.single().target)
            assertEquals(TypeRefTarget.Layout(requireNotNull(middle.previousVersion).id),
                requireNotNull(leaf.previousVersion).layout.supertypes.single().target)

            bytes.objectStore(schema).session().use { session ->
                for ((id, label) in listOf(old to "old", current to "current")) {
                    val fields = assertIs<Map<*, *>>(schema.readPayload(bytes.session().use { it.load(id) }))
                    assertEquals(setOf("label", "payload", "related"), fields.keys)
                    assertEquals(listOf(7, null), fields["payload"])
                    if (id == old) assertIs<VersionId>(fields["related"]) else assertIs<java.util.UUID>(fields["related"])
                    val actual = session.get(id, Leaf::class)
                    assertEquals(label, actual.label)
                    assertEquals(Related(label), actual.related)
                    assertEquals(fields["payload"], actual.payload)
                }
            }
        }
    }
}
