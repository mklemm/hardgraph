/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.mvstore

import java.nio.file.Path
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import net.codesup.hardgraph.core.meta.Identifiable
import net.codesup.hardgraph.core.store.objectStore
import org.junit.jupiter.api.io.TempDir

/** Exercises the README's Arthur and Tricia examples with committed MVStore records. */
class ReadmeReferenceExampleTest {
    @TempDir lateinit var directory: Path

    data class Address(override val id: UUID, val street: String, val town: String) : Identifiable
    data class Person(override val id: UUID, val name: String, val address: Address) : Identifiable
    data class InlineAddress(val street: String, val town: String)
    data class PersonWithInlineAddress(override val id: UUID, val name: String, val address: InlineAddress) : Identifiable

    @Test
    fun arthurReadsTheLatestAddressOnlyThroughASoftReference() {
        for (soft in listOf(false, true)) {
            val file = directory.resolve(if (soft) "soft.mv" else "hard.mv")
            val arthursId = UUID.randomUUID()
            val addressId = UUID.randomUUID()
            val originalAddressRevision = MVStoreByteStore(file).use { bytes ->
                val store = bytes.objectStore {
                    referenceClass<Person> {
                        property(Person::address) { if (soft) softReference() else hardReference() }
                    }
                }
                val original = store.session {
                    val arthur = Person(arthursId, "Arthur", Address(addressId, "street 1", "town 1"))
                    assertEquals(arthursId, put(arthur).objectId)
                    checkNotNull(latestId(addressId))
                }
                store.session {
                    val arthur = get(arthursId, Person::class)
                    assertEquals(addressId, arthur.address.id)
                    val moved = put(arthur.address.copy(street = "different street"))
                    assertEquals(addressId, moved.objectId)
                    assertEquals(moved, latestId(addressId))
                }
                original
            }
            MVStoreByteStore(file).use { bytes ->
                bytes.objectStore().session().invoke {
                    val arthur = get(arthursId, Person::class)
                    assertEquals(if (soft) "different street" else "street 1", arthur.address.street)
                    assertEquals("town 1", arthur.address.town)
                    assertEquals("street 1", get(originalAddressRevision, Address::class).street)
                    assertEquals("different street", get(addressId, Address::class).street)
                    assertEquals(arthursId, latestId(arthursId)?.objectId)
                }
            }
        }
    }

    @Test
    fun arthurAndTriciaShareAReferencedAddressButGetSeparateInlineValues() {
        for (mode in listOf("reference", "inline property", "value type")) {
            MVStoreByteStore(directory.resolve("$mode.mv")).use { bytes ->
                val store = bytes.objectStore {
                    referenceClass<Person> {
                        if (mode == "inline property") property(Person::address) { inlineValue() }
                    }
                    if (mode == "value type") valueClass<Address>()
                }
                val address = Address(UUID.randomUUID(), "7, Baker Street", "London")
                val arthursId = UUID.randomUUID()
                val triciasId = UUID.randomUUID()
                store.session().invoke {
                    put(Person(arthursId, "Arthur", address))
                    put(Person(triciasId, "Tricia", address))
                }
                store.session().invoke {
                    val arthur = get(arthursId, Person::class)
                    val tricia = get(triciasId, Person::class)
                    assertEquals(address, arthur.address)
                    assertEquals(address, tricia.address)
                    if (mode == "reference") {
                        assertSame(arthur.address, tricia.address)
                        assertSame(arthur.address, get(address.id, Address::class))
                    } else {
                        assertNotSame(arthur.address, tricia.address)
                        assertNull(find(address.id, Address::class))
                    }
                }
            }
        }
    }

    @Test
    fun inlineAddressDoesNotNeedAnIdProperty() {
        MVStoreByteStore(directory.resolve("inline-without-id.mv")).use { bytes ->
            val store = bytes.objectStore {
                referenceClass<PersonWithInlineAddress>()
                valueClass<InlineAddress>()
            }
            val address = InlineAddress("7, Baker Street", "London")
            val (arthur, tricia) = store.session().invoke {
                put(PersonWithInlineAddress(UUID.randomUUID(), "Arthur", address)) to
                    put(PersonWithInlineAddress(UUID.randomUUID(), "Tricia", address))
            }
            store.session().invoke {
                val first = get(arthur, PersonWithInlineAddress::class).address
                val second = get(tricia, PersonWithInlineAddress::class).address
                assertEquals(address, first)
                assertEquals(address, second)
                assertNotSame(first, second)
            }
        }
    }
}
