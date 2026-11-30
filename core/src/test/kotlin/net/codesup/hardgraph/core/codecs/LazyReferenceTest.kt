/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.codecs

import java.io.ByteArrayOutputStream
import java.nio.file.Path
import java.util.UUID
import java.lang.reflect.InvocationTargetException
import net.codesup.hardgraph.core.meta.ClassRegistry
import net.codesup.hardgraph.core.meta.persistent.StoredClassRegistry
import net.codesup.hardgraph.core.meta.persistent.StoredClassLayout
import net.codesup.hardgraph.core.store.ByteStore
import net.codesup.hardgraph.core.store.ByteStoreSession
import net.codesup.hardgraph.core.store.ObjectStore
import net.codesup.hardgraph.core.store.ServerSession
import net.codesup.hardgraph.core.store.StorePartition
import net.codesup.hardgraph.core.store.StoredObject
import net.codesup.hardgraph.core.store.StoredType
import net.codesup.hardgraph.core.store.putVersionId
import net.codesup.hardgraph.core.store.objectStore
import net.codesup.hardgraph.core.stream.StreamDataSink
import net.codesup.hardgraph.core.store.VersionId
import kotlin.io.path.createDirectories
import kotlin.io.path.createTempDirectory
import kotlin.io.path.deleteRecursively
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.readBytes
import kotlin.io.path.writeBytes
import kotlin.io.path.writeText
import kotlin.reflect.KClass
import kotlin.reflect.KProperty1
import kotlin.reflect.full.memberProperties
import kotlin.reflect.full.primaryConstructor
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class LazyReferenceTest {
    @Test
    fun rejectsAnOptInOnAnUnenhancedClass() {
        val failure = assertFailsWith<IllegalArgumentException> {
            ClassRegistry.build {
                referenceClass<LazyFixtureOwner> { property(LazyFixtureOwner::target) { hardReference(lazy = true) } }
            }
        }
        assertContains(failure.message.orEmpty(), "LazyFixtureOwner.target")
    }

    @Test
    fun readsAnExistingRecordWithTheEnhancedClass() {
        val reads = mutableListOf<VersionId>()
        val bytes = countingStore(reads)
        val original = ClassRegistry.build { referenceClasses(LazyFixtureOwner::class, LazyFixtureTarget::class) }
        val writer = ObjectStore(bytes, original, original.createCodecs())
        val owner = LazyFixtureOwner(LazyFixtureTarget("existing"))
        val (ownerId, targetId) = writer.session().use { session ->
            val targetId = session.put(owner.target)
            val ownerId = session.put(owner)
            session.commit()
            ownerId to targetId
        }
        val enhanced = enhanceFixture(LazyFixtureOwner::class, "target")
        val primary = requireNotNull(enhanced.primaryConstructor)
        assertEquals(LazyFixtureOwner::class.primaryConstructor!!.parameters.map { it.name to it.type },
            primary.parameters.map { it.name to it.type })
        val target = enhanced.memberProperties.single { it.name == "target" }
        val ordinary = primary.callBy(mapOf(primary.parameters.first() to owner.target))
        assertSame(owner.target, target.get(ordinary))
        assertEquals("default", enhanced.memberProperties.single { it.name == "label" }.get(ordinary))
        val history = StoredClassRegistry(original.classes.map { checkNotNull(it.updatedVersion) })
        val restored = ClassRegistry.fromStored(history) {
            referenceClass(enhanced) { property(target) { lazyResolution() } }
            referenceClass<LazyFixtureTarget>()
        }
        assertEquals(original.layoutFor(LazyFixtureOwner::class).id, restored.layoutFor(enhanced).id)
        val reader = ObjectStore(bytes, restored, restored.createCodecs())
        reads.clear()
        val loaded = reader.session().use { session ->
            val instance = session.get(ownerId, enhanced)
            assertEquals(listOf(ownerId), reads)
            val storedAgain = session.put(VersionId(UUID.randomUUID()), instance)
            assertEquals(listOf(ownerId), reads)
            assertEquals(listOf(targetId), session.storeSession.load(storedAgain).hardReferences)
            val materialized = enhanced.members.single { it.name == "component1" }.call(instance)
            assertEquals(owner.target, materialized)
            assertSame(materialized, target.get(instance))
            assertEquals(1, reads.count { it == targetId })
            instance
        }
        assertEquals(owner.target, target.get(loaded))
        val detached = reader.session().use { it.get(ownerId, enhanced) }
        assertIs<IllegalStateException>(assertFailsWith<InvocationTargetException> { target.get(detached) }.cause)
    }

    @Test
    fun historicalHardReferenceAndCurrentSoftReferenceUseTheirOwnTokens() {
        val reads = mutableListOf<VersionId>()
        val bytes = countingStore(reads)
        val original = ClassRegistry.build { referenceClasses(LazyFixtureOwner::class, LazyFixtureTarget::class) }
        val writer = ObjectStore(bytes, original, original.createCodecs())
        val old = LazyFixtureTarget("old")
        val (oldOwner, oldTarget) = writer.session().use { session ->
            val targetId = session.put(old)
            val ownerId = session.put(LazyFixtureOwner(old))
            session.commit()
            ownerId to targetId
        }

        val enhanced = enhanceFixture(LazyFixtureOwner::class, "target")
        val target = enhanced.memberProperties.single { it.name == "target" }
        val history = StoredClassRegistry(original.classes.map { checkNotNull(it.updatedVersion) })
        val current = ClassRegistry.fromStored(history) {
            referenceClass(enhanced) { property(target) { softReference(lazy = true) } }
            referenceClass<LazyFixtureTarget>()
        }
        val reader = ObjectStore(bytes, current, current.createCodecs())
        current.layoutFor(LazyFixtureTarget::class).identityManager.assignId(old, oldTarget)
        reads.clear()
        reader.session().use { session ->
            val oldInstance = session.get(oldOwner, enhanced)
            assertEquals(listOf(oldOwner), reads)
            val newOwner = session.put(requireNotNull(enhanced.primaryConstructor).call(old, "new owner"))
            val newInstance = session.get(newOwner, enhanced)
            assertEquals(listOf(oldOwner, newOwner), reads)
            val newTarget = LazyFixtureTarget("new")
            session.put(oldTarget.next(), newTarget)
            assertEquals(old, target.get(newInstance))
            assertSame(target.get(newInstance), target.get(oldInstance))
            val latestInstance = session.get(session.put(VersionId(UUID.randomUUID()), oldInstance), enhanced)
            assertEquals(newTarget, target.get(latestInstance))
        }
    }

    @Test
    fun lazyResolutionFalseFetchesReferenceWhileDecodingEnhancedOwner() {
        val reads = mutableListOf<VersionId>()
        val fixture = lazySoftReferenceFixture(countingStore(reads), lazy = false)
        reads.clear()

        val detached = fixture.store.session().use { session ->
            session.get(fixture.ownerId, fixture.model).also {
                assertEquals(listOf(fixture.ownerId, fixture.targetId), reads)
            }
        }

        assertEquals(LazyFixtureTarget("original"), fixture.target.get(detached))
        assertEquals(listOf(fixture.ownerId, fixture.targetId), reads)
    }

    @Test
    fun lazySoftReferenceWithNoVisibleRevisionFailsDuringOwnerRead() {
        val fixture = lazySoftReferenceFixture()
        fixture.store.session().use { session ->
            session.delete(fixture.targetId)
            session.commit()
        }
        fixture.store.session().use { session ->
            assertNull(session.latestId(fixture.targetId.objectId))
            val failure = assertFailsWith<NoSuchElementException> { session.get(fixture.ownerId, fixture.model) }
            assertEquals("No stored versions for object ${fixture.targetId.objectId}", failure.message)
            assertFalse(session.isRollbackOnly)
        }
    }

    @Test
    fun missingSelectedSoftRevisionFailsOnAccessAndRollsBack() {
        val fixture = lazySoftReferenceFixture()
        val latest = fixture.targetId.next()
        fixture.store.session().use { session ->
            val owner = session.get(fixture.ownerId, fixture.model)
            session.put(latest, LazyFixtureTarget("replacement"))
            session.delete(fixture.targetId)
            assertEquals(latest, session.latestId(fixture.targetId.objectId))
            assertFalse(session.isRollbackOnly)

            val failure = assertIs<NoSuchElementException>(
                assertFailsWith<InvocationTargetException> { fixture.target.get(owner) }.cause
            )
            assertContains(failure.message.orEmpty(), fixture.targetId.toString())
            assertTrue(session.isRollbackOnly)
            assertSame(failure, assertFailsWith<IllegalStateException> { session.commit() }.cause)
        }
        fixture.store.session().use { session ->
            assertNull(session.find(latest, LazyFixtureTarget::class))
            val owner = session.get(fixture.ownerId, fixture.model)
            assertEquals(LazyFixtureTarget("original"), fixture.target.get(owner))
        }
    }

    @Test
    fun lazyReferencesAfterCommit() {
        verifyLazyReferencesAfterTransactionEnds(ServerSession::commit)
    }

    @Test
    fun lazyReferencesAfterRollback() {
        verifyLazyReferencesAfterTransactionEnds(ServerSession::rollback)
    }

    private fun verifyLazyReferencesAfterTransactionEnds(finish: (ServerSession) -> Unit) {
        val fixture = lazySoftReferenceFixture()
        val secondOwner = fixture.store.session().use { session ->
            val target = session.get(fixture.targetId, LazyFixtureTarget::class)
            val instance = requireNotNull(fixture.model.primaryConstructor).call(target, "second owner")
            session.put(instance).also { session.commit() }
        }

        fixture.store.session().use { session ->
            val first = session.get(fixture.ownerId, fixture.model)
            val second = session.get(secondOwner, fixture.model)
            val resolved = fixture.target.get(first)
            assertEquals(LazyFixtureTarget("original"), resolved)

            finish(session)

            // Check before use closes the session so this exercises the transaction boundary itself.
            assertSame(resolved, fixture.target.get(first))
            val failure = assertIs<IllegalStateException>(
                assertFailsWith<InvocationTargetException> { fixture.target.get(second) }.cause
            )
            assertEquals("Cannot resolve reference ${fixture.targetId} after its session closed", failure.message)
        }
    }

    private data class LazySoftReferenceFixture(
        val store: ObjectStore,
        val model: KClass<Any>,
        val target: KProperty1<Any, *>,
        val ownerId: VersionId,
        val targetId: VersionId,
    )

    private fun lazySoftReferenceFixture(
        bytes: ByteStore = MemoryStore(), lazy: Boolean = true,
    ): LazySoftReferenceFixture {
        val model = enhanceFixture(LazyFixtureOwner::class, "target")
        val target = model.memberProperties.single { it.name == "target" }
        val store = bytes.objectStore {
            referenceClass(model) {
                property(target) {
                    softReference()
                    lazyResolution(lazy)
                }
            }
            referenceClass<LazyFixtureTarget>()
        }
        val initial = LazyFixtureTarget("original")
        val (ownerId, targetId) = store.session().use { session ->
            val targetId = session.put(initial)
            val ownerId = session.put(requireNotNull(model.primaryConstructor).call(initial, "owner"))
            session.commit()
            ownerId to targetId
        }
        return LazySoftReferenceFixture(store, model, target, ownerId, targetId)
    }

    @Test
    fun preservesIdentityAcrossDeferredCyclesAndReadsStoredNulls() {
        val model = enhanceFixture(LazyFixtureNode::class, "next")
        val next = model.memberProperties.single { it.name == "next" }
        val registry = ClassRegistry.build { referenceClass(model) { property(next) { hardReference(lazy = true) } } }
        val type = StoredType(registry.layoutFor(model).id)
        val bytes = MemoryStore()
        val store = ObjectStore(bytes, registry, registry.createCodecs())
        val a = VersionId(UUID.randomUUID())
        val b = VersionId(UUID.randomUUID())
        val c = VersionId(UUID.randomUUID())
        store.publishSchema()
        bytes.session().use { session ->
            session.insertGraph(mapOf(
                a to nodeRecord(type, "a", b),
                b to nodeRecord(type, "b", a),
                c to nodeRecord(type, "c", null),
            ), StorePartition.Objects)
            session.commit()
        }
        store.session().use { session ->
            val owner = session.get(a, model)
            val other = requireNotNull(next.get(owner))
            assertSame(owner, next.get(other))
            assertSame(other, session.get(b, model))
            assertNull(next.get(session.get(c, model)))
        }
    }

    @Test
    fun caughtDeferredFailurePreventsCommit() {
        val model = enhanceFixture(LazyFixtureNode::class, "next")
        val next = model.memberProperties.single { it.name == "next" }
        val registry = ClassRegistry.build { referenceClass(model) { property(next) { hardReference(lazy = true) } } }
        val type = StoredType(registry.layoutFor(model).id)
        val bytes = MemoryStore()
        val store = ObjectStore(bytes, registry, registry.createCodecs())
        val owner = VersionId(UUID.randomUUID())
        val missing = VersionId(UUID.randomUUID())
        store.publishSchema()
        bytes.session().use { session ->
            // Simulate a dangling token without registering an outgoing edge for the absent revision.
            session.store(owner, type, nodeRecord(type, "owner", missing).bytes)
            session.commit()
        }
        val pending = VersionId(UUID.randomUUID())
        store.session().use { session ->
            val instance = session.get(owner, model)
            session.put(pending, requireNotNull(model.primaryConstructor).call("pending", null))
            val failure = assertFailsWith<InvocationTargetException> { next.get(instance) }.cause
            assertIs<NoSuchElementException>(failure)
            assertTrue(session.isRollbackOnly)
            val commitFailure = assertFailsWith<IllegalStateException> { session.commit() }
            assertSame(failure, commitFailure.cause)
        }
        store.session().use { session -> assertNull(session.find(pending, model)) }
    }

    @Test
    fun successfulDeferredRetryKeepsOriginalRollbackCause() {
        val originalFailure = IllegalStateException("Temporary target read failure")
        var failOn: VersionId? = null
        val reads = mutableListOf<VersionId>()
        val bytes = countingStore(reads) { id ->
            if (id == failOn) {
                failOn = null
                throw originalFailure
            }
        }
        val fixture = lazySoftReferenceFixture(bytes)
        reads.clear()
        fixture.store.session().use { session ->
            val owner = session.get(fixture.ownerId, fixture.model)
            assertEquals(listOf(fixture.ownerId), reads)
            failOn = fixture.targetId
            val first = assertFailsWith<InvocationTargetException> { fixture.target.get(owner) }
            assertSame(originalFailure, first.cause)
            assertTrue(session.isRollbackOnly)

            val resolved = fixture.target.get(owner)
            assertEquals(LazyFixtureTarget("original"), resolved)
            assertSame(resolved, fixture.target.get(owner))
            assertEquals(listOf(fixture.ownerId, fixture.targetId), reads)
            assertTrue(session.isRollbackOnly)
            val commitFailure = assertFailsWith<IllegalStateException> { session.commit() }
            assertSame(originalFailure, commitFailure.cause)
        }
    }

    @Test
    fun deferredWrongTypeMarksOriginatingTransactionRollbackOnly() {
        val model = enhanceFixture(LazyFixtureNode::class, "next")
        val next = model.memberProperties.single { it.name == "next" }
        val registry = ClassRegistry.build {
            referenceClass(model) { property(next) { hardReference(lazy = true) } }
            referenceClass<LazyFixtureTarget>()
        }
        val bytes = MemoryStore()
        val store = ObjectStore(bytes, registry, registry.createCodecs())
        val owner = VersionId(UUID.randomUUID())
        val wrong = VersionId(UUID.randomUUID())
        store.session().use { session ->
            session.put(wrong, LazyFixtureTarget("wrong type"))
            session.commit()
        }
        bytes.session().use { session ->
            val type = StoredType(registry.layoutFor(model).id)
            session.insert(owner, type, nodeRecord(type, "owner", wrong).bytes, StorePartition.Objects, listOf(wrong))
            session.commit()
        }

        store.session().use { session ->
            val loaded = session.get(owner, model)
            assertFalse(session.isRollbackOnly)
            val failure = assertIs<IllegalArgumentException>(
                assertFailsWith<InvocationTargetException> { next.get(loaded) }.cause
            )
            assertContains(failure.message.orEmpty(), model.java.name)
            assertTrue(session.isRollbackOnly)
            assertSame(failure, assertFailsWith<IllegalStateException> { session.commit() }.cause)
        }
    }

    @Test
    fun caughtReentrantResolutionMarksOriginatingTransactionRollbackOnly() {
        val model = enhanceFixture(LazyFixtureNode::class, "next")
        val next = model.memberProperties.single { it.name == "next" }
        val primary = requireNotNull(model.primaryConstructor)
        val registry = ClassRegistry.build { referenceClass(model) { property(next) { hardReference(lazy = true) } } }
        val target = VersionId(UUID.randomUUID())
        val owner = VersionId(UUID.randomUUID())
        var duringLoad: () -> Unit = {}
        val bytes = countingStore(mutableListOf()) { if (it == target) duringLoad() }
        val store = ObjectStore(bytes, registry, registry.createCodecs())
        store.session().use { session ->
            val child = primary.call("child", null)
            session.put(target, child)
            session.put(owner, primary.call("owner", child))
            session.commit()
        }

        store.session().use { session ->
            val loaded = session.get(owner, model)
            assertFalse(session.isRollbackOnly)
            var caught: IllegalStateException? = null
            duringLoad = {
                // Catch the inner failure and let the outer load finish.
                caught = assertIs<IllegalStateException>(
                    assertFailsWith<InvocationTargetException> { next.get(loaded) }.cause
                )
                assertEquals("Reentrant resolution of reference $target", caught?.message)
                assertTrue(session.isRollbackOnly)
            }
            assertEquals(primary.call("child", null), next.get(loaded))
            assertSame(requireNotNull(caught), assertFailsWith<IllegalStateException> { session.commit() }.cause)
        }
    }

    @Test
    fun savingDetachedPartiallyLoadedListToAnotherStoreRollsBack() {
        val source = MemoryStore().objectStore {
            referenceClass<LazyFixtureList> { property(LazyFixtureList::targets) { lazyResolution() } }
            referenceClass<LazyFixtureTarget>()
        }
        val destination = ObjectStore(MemoryStore(), source.classRegistry, source.codecRegistry)
        val ownerId = VersionId(UUID.randomUUID())
        val firstId = VersionId(UUID.randomUUID())
        val unresolvedId = VersionId(UUID.randomUUID())
        val first = LazyFixtureTarget("materialized")
        val second = LazyFixtureTarget("unresolved")
        source.session().use { session ->
            session.put(firstId, first)
            session.put(unresolvedId, second)
            session.put(ownerId, LazyFixtureList(listOf(first, second)))
            session.commit()
        }

        val detached = source.session().use { session ->
            session.get(ownerId, LazyFixtureList::class).also { assertEquals(first, it.targets[0]) }
        }
        assertEquals(first, detached.targets[0])
        assertEquals(2, detached.targets.size)

        destination.session().use { session ->
            val failure = assertFailsWith<IllegalStateException> { session.put(ownerId, detached) }
            assertEquals("Cannot resolve reference $unresolvedId after its session closed", failure.message)
            assertTrue(session.isRollbackOnly)
            // Encoding reached the materialized child before the unresolved one failed.
            assertEquals(first, session.get(firstId, LazyFixtureTarget::class))
            assertNull(session.find(ownerId, LazyFixtureList::class))
            val commitFailure = assertFailsWith<IllegalStateException> { session.commit() }
            assertSame(failure, commitFailure.cause)
        }
        destination.session().use { session ->
            assertNull(session.find(ownerId, LazyFixtureList::class))
            assertNull(session.find(firstId, LazyFixtureTarget::class))
            assertNull(session.find(unresolvedId, LazyFixtureTarget::class))
        }
    }

    @Test
    fun renamedReferenceRemainsLazyOnEarlierLayout() {
        val fixture = previousLayoutFixture()
        val model = enhanceFixture(LazyFixtureRenamed::class, "target")
        val target = model.memberProperties.single { it.name == "target" }
        // Keep the class history and wire bytes while binding both revisions to the new JVM class.
        val original = fixture.layouts.single { it.layout.className == LazyFixturePrevious::class.java.name }
        val renamed = original.copy(layout = original.layout.copy(className = model.java.name))
        val history = StoredClassRegistry(fixture.layouts.map { if (it == original) renamed else it })
        val registry = ClassRegistry.fromStored(history) {
            referenceClass(model) {
                property(target) {
                    renamedFrom("legacyTarget")
                    lazyResolution()
                }
            }
            referenceClass<LazyFixtureTarget>()
        }
        val field = registry.layoutFor(model).propertyLayouts.single()
        assertEquals(original.layout.propertyLayouts.single().localId, field.localId)
        assertEquals("target", field.storedName)
        ObjectStore(fixture.bytes, registry, registry.createCodecs()).session().use { session ->
            val loaded = session.get(fixture.ownerId, model)
            assertEquals(listOf(fixture.ownerId), fixture.reads)
            assertEquals(fixture.target, target.get(loaded))
            assertEquals(listOf(fixture.ownerId, fixture.targetId), fixture.reads)
        }
    }

    @Test
    fun explicitHistoricalAliasKeepsReferenceLazy() {
        val fixture = previousLayoutFixture()
        val model = enhanceFixture(LazyFixtureAlias::class, "legacyTarget")
        val target = model.memberProperties.single { it.name == "legacyTarget" }
        val registry = ClassRegistry.fromStored(StoredClassRegistry(fixture.layouts)) {
            referenceClass(model) {
                readAlias(LazyFixturePrevious::class.java.name)
                property(target) { lazyResolution() }
            }
            referenceClass<LazyFixtureTarget>()
        }
        ObjectStore(fixture.bytes, registry, registry.createCodecs()).session().use { session ->
            val loaded = session.get(fixture.ownerId, model)
            assertEquals(listOf(fixture.ownerId), fixture.reads)
            assertEquals(fixture.target, target.get(loaded))
            assertEquals(listOf(fixture.ownerId, fixture.targetId), fixture.reads)
        }
    }

    @Test
    fun missingOptionalArgumentMaterializesDeferredTargetForConstructorDefault() {
        val fixture = previousLayoutFixture()
        val model = enhanceFixture(LazyFixtureDefault::class, "legacyTarget")
        val target = model.memberProperties.single { it.name == "legacyTarget" }
        val label = model.memberProperties.single { it.name == "label" }
        val registry = ClassRegistry.fromStored(StoredClassRegistry(fixture.layouts)) {
            referenceClass(model) {
                readAlias(LazyFixturePrevious::class.java.name)
                property(target) { lazyResolution() }
            }
            referenceClass<LazyFixtureTarget>()
        }
        val detached = ObjectStore(fixture.bytes, registry, registry.createCodecs()).session().use { session ->
            session.get(fixture.ownerId, model).also {
                assertEquals(listOf(fixture.ownerId, fixture.targetId), fixture.reads)
                assertEquals(fixture.target.name, label.get(it))
            }
        }
        assertEquals(fixture.target, target.get(detached))
    }

    @Test
    fun nullableHardReferenceElementsInLazyListsAndSets() {
        verifyNullableCollectionReferences(soft = false)
    }

    @Test
    fun nullableSoftReferenceElementsSelectRevisionsWhenLazyCollectionsAreDecoded() {
        verifyNullableCollectionReferences(soft = true)
    }

    private fun verifyNullableCollectionReferences(soft: Boolean) {
        val reads = mutableListOf<VersionId>()
        val store = countingStore(reads).objectStore {
            referenceClass<LazyFixtureNullableCollections> {
                property(LazyFixtureNullableCollections::list) {
                    type { argument(0) { if (soft) softReference() else hardReference() } }
                    lazyResolution()
                }
                property(LazyFixtureNullableCollections::set) {
                    type { argument(0) { if (soft) softReference() else hardReference() } }
                    lazyResolution()
                }
            }
            referenceClass<LazyFixtureTarget>()
        }
        val oldListItem = LazyFixtureTarget("list original")
        val oldSetItem = LazyFixtureTarget("set original")
        val newListItem = LazyFixtureTarget("list replacement")
        val newSetItem = LazyFixtureTarget("set replacement")
        val ownerId = VersionId(UUID.randomUUID())
        val listId = VersionId(UUID.randomUUID())
        val setId = VersionId(UUID.randomUUID())
        val latestListId = listId.next()
        val latestSetId = setId.next()
        store.session().use { session ->
            session.put(listId, oldListItem)
            session.put(setId, oldSetItem)
            session.put(ownerId, LazyFixtureNullableCollections(listOf(null, oldListItem, null), setOf(null, oldSetItem)))
            session.commit()
        }

        reads.clear()
        store.session().use { session ->
            val owner = session.get(ownerId, LazyFixtureNullableCollections::class)
            assertEquals(3, owner.list.size)
            assertNull(owner.list[0])
            assertNull(owner.list[2])
            assertEquals(listOf(ownerId), reads)
            session.put(latestListId, newListItem)
            session.put(latestSetId, newSetItem)
            assertEquals(oldListItem, owner.list[1])
            assertEquals(listOf(ownerId, listId), reads)
            assertEquals(setOf(null, oldSetItem), owner.set)
            assertEquals(listOf(ownerId, listId, setId), reads)
            session.commit()
        }

        reads.clear()
        store.session().use { session ->
            val owner = session.get(ownerId, LazyFixtureNullableCollections::class)
            assertEquals(listOf(ownerId), reads)
            val expectedList = if (soft) newListItem else oldListItem
            val expectedSet = if (soft) newSetItem else oldSetItem
            assertEquals(listOf(null, expectedList, null), owner.list)
            assertEquals(setOf(null, expectedSet), owner.set)
            assertEquals(listOf(ownerId, if (soft) latestListId else listId, if (soft) latestSetId else setId), reads)
        }
    }

    private data class PreviousLayoutFixture(
        val bytes: ByteStore,
        val layouts: List<StoredClassLayout>,
        val reads: List<VersionId>,
        val ownerId: VersionId,
        val targetId: VersionId,
        val target: LazyFixtureTarget,
    )

    private fun previousLayoutFixture(): PreviousLayoutFixture {
        val reads = mutableListOf<VersionId>()
        val bytes = countingStore(reads)
        val registry = ClassRegistry.build { referenceClasses(LazyFixturePrevious::class, LazyFixtureTarget::class) }
        val oldStore = ObjectStore(bytes, registry, registry.createCodecs())
        val target = LazyFixtureTarget("historical")
        val (ownerId, targetId) = oldStore.session().use { session ->
            val targetId = session.put(target)
            val ownerId = session.put(LazyFixturePrevious(target))
            session.commit()
            ownerId to targetId
        }
        reads.clear()
        return PreviousLayoutFixture(bytes, registry.classes.map { checkNotNull(it.updatedVersion) },
            reads, ownerId, targetId, target)
    }

    private fun countingStore(reads: MutableList<VersionId>, beforeLoad: (VersionId) -> Unit = {}): ByteStore {
        val memory = MemoryStore()
        return object : ByteStore by memory {
            override fun session(): ByteStoreSession {
                val delegate = memory.session()
                return object : ByteStoreSession by delegate {
                    override fun load(id: VersionId, partition: StorePartition): StoredObject {
                        if (partition == StorePartition.Objects) beforeLoad(id)
                        return delegate.load(id, partition).also { if (partition == StorePartition.Objects) reads += id }
                    }
                }
            }
        }
    }

    private fun nodeRecord(type: StoredType, name: String, next: VersionId?): StoredObject {
        val bytes = ByteArrayOutputStream()
        StreamDataSink(bytes).use { sink ->
            sink.putString(name)
            sink.nullable(next) { putVersionId(it) }
        }
        return StoredObject(type, bytes.toByteArray(), hardReferences = listOfNotNull(next))
    }

    @OptIn(ExperimentalPathApi::class)
    private fun enhanceFixture(model: KClass<*>, property: String): KClass<Any> {
        val root = createTempDirectory("hardgraph-lazy")
        try {
            val original = model.java
            val path = original.name.replace('.', '/') + ".class"
            val input = root.resolve("input")
            val output = root.resolve("output")
            val source = input.resolve(path)
            source.parent.createDirectories()
            source.writeBytes(original.classLoader.getResourceAsStream(path)!!.use { it.readAllBytes() })
            val manifest = root.resolve("manifest").also { it.writeText("${original.name}#$property\n") }
            val java = Path.of(System.getProperty("java.home"), "bin", "java").toString()
            val process = ProcessBuilder(java, System.getProperty("hardgraph.lazyEnhancer"),
                manifest.toString(), input.toString(), output.toString()).redirectErrorStream(true).start()
            val log = process.inputStream.bufferedReader().use { it.readText() }
            assertEquals(0, process.waitFor(), log)
            val code = output.resolve(path).readBytes()
            val loader = object : ClassLoader(original.classLoader) {
                fun defineFixture(): Class<*> = defineClass(original.name, code, 0, code.size)
            }
            @Suppress("UNCHECKED_CAST")
            return loader.defineFixture().kotlin as KClass<Any>
        } finally {
            root.deleteRecursively()
        }
    }
}

data class LazyFixtureOwner(val target: LazyFixtureTarget, val label: String = "default")
data class LazyFixtureTarget(val name: String)
data class LazyFixtureNode(val name: String, val next: LazyFixtureNode?)
data class LazyFixtureList(val targets: List<LazyFixtureTarget>)
data class LazyFixturePrevious(val legacyTarget: LazyFixtureTarget)
data class LazyFixtureRenamed(val target: LazyFixtureTarget)
data class LazyFixtureAlias(val legacyTarget: LazyFixtureTarget)
data class LazyFixtureDefault(val legacyTarget: LazyFixtureTarget, val label: String = legacyTarget.name)
data class LazyFixtureNullableCollections(val list: List<LazyFixtureTarget?>, val set: Set<LazyFixtureTarget?>)
