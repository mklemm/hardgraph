/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.timebill

import com.kscs.timebill.persistence.entities.WorkspaceEntity
import jakarta.persistence.EntityManager
import jakarta.persistence.metamodel.*
import java.lang.reflect.Field
import java.nio.file.Path
import java.util.IdentityHashMap
import kotlin.test.*
import net.codesup.hardgraph.objectio.Session
import net.codesup.hardgraph.objectio.meta.Identifiable
import net.codesup.hardgraph.objectio.store.VersionId
import net.codesup.hardgraph.store.MVStoreByteStore
import net.codesup.hardgraph.timebill.model.BinaryValue
import net.codesup.hardgraph.timebill.model.Workspace

internal fun compareWorkspaceGraphs(source: Path, destination: Path) {
    openTimebillSnapshot(source).use { factory ->
        factory.runInTransaction { em ->
            val rows = em.createQuery("select w from WorkspaceEntity w", WorkspaceEntity::class.java).resultList
            assertTrue(rows.isNotEmpty(), "Expected a persisted workspace")
            MVStoreByteStore(destination).use { bytes ->
                val store = bytes.timebillStore()
                store.session().use { session ->
                    val layout = store.classRegistry.layoutFor(Workspace::class).id
                    val workspaces = session.findAllByLayout<Workspace>(layout).map { it.second }
                    assertEquals(rows.size, workspaces.size, "Workspace count")
                    val comparison = MappedProperties(em, session)
                    for (row in rows) {
                        val workspace = workspaces.single { it.sourceId == row.id }
                        comparison.compare(em.metamodel.entity(WorkspaceEntity::class.java), row, workspace, "Workspace")
                    }
                }
            }
        }
    }
}

/** Walks EclipseLink's field-access metamodel directly, including embedded values and associations. */
private class MappedProperties(private val em: EntityManager, private val session: Session) {
    private val compared = IdentityHashMap<Any, VersionId>()

    fun compare(type: ManagedType<*>, expected: Any, actual: Any, path: String) {
        val modelName = type.javaType.simpleName.removeSuffix("Entity").removeSuffix("Embeddable")
        assertEquals(modelName, actual.javaClass.simpleName, "$path type")
        if (type is EntityType<*>) {
            val revision = assertIs<Identifiable>(actual, path).id
            val previous = compared.put(expected, revision)
            if (previous != null) {
                assertEquals(previous, revision, "$path shared revision")
                return
            }
        }
        for (attribute in type.attributes) {
            val name = attribute.name
            val field = attribute.javaMember as Field
            field.trySetAccessible()
            val value = field.get(expected)
            val modelField = when {
                name == "id" -> actual.javaClass.getDeclaredField("sourceId")
                else -> actual.javaClass.declaredFields.singleOrNull { it.name == name }
                    ?: actual.javaClass.getDeclaredField(name + "Id")
            }
            modelField.trySetAccessible()
            val stored = modelField.get(actual)
            val location = "$path.$name"
            if (attribute is PluralAttribute<*, *, *>) {
                compareCollection(attribute, value as Collection<*>, assertIs<Collection<*>>(stored, location), location)
            } else {
                compareValue((attribute as SingularAttribute<*, *>).type, value, stored, location)
            }
        }
    }

    private fun compareCollection(attribute: PluralAttribute<*, *, *>, values: Collection<*>, stored: Collection<*>, path: String) {
        assertEquals(values.size, stored.size, "$path size")
        val element = attribute.elementType
        if (attribute.collectionType == PluralAttribute.CollectionType.SET) {
            assertIs<Set<*>>(stored, path)
            if (element is EntityType<*>) {
                val id = element.singularAttributes.single { it.isId }
                val field = if (id.name == "id") "sourceId" else id.name
                for (value in values) {
                    val key = em.entityManagerFactory.persistenceUnitUtil.getIdentifier(value)
                    val match = stored.single { item ->
                        item!!.javaClass.getDeclaredField(field).apply { trySetAccessible() }.get(item) == key
                    }
                    compareValue(element, value, match, "$path[]")
                }
            } else assertEquals(values, stored, path)
        } else {
            val list = assertIs<List<*>>(stored, path)
            values.forEachIndexed { i, value -> compareValue(element, value, list[i], "$path[$i]") }
        }
    }

    private fun compareValue(type: Type<*>, expected: Any?, stored: Any?, path: String) {
        when {
            expected == null -> assertNull(stored, path)
            type is ManagedType<*> -> {
                val target = if (stored is VersionId) session.get(stored, Identifiable::class) else stored
                compare(type, expected, assertNotNull(target, path), path)
            }
            expected is ByteArray -> assertTrue(expected.contentEquals(assertIs<BinaryValue>(stored, path).bytes()), path)
            else -> assertTrue(expected == stored, "$path differs")
        }
    }
}
