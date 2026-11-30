/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.timebill

import com.kscs.timebill.persistence.entities.*
import jakarta.persistence.Persistence
import java.math.BigDecimal
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import kotlin.test.*
import net.codesup.hardgraph.core.codecs.BinaryValue
import net.codesup.hardgraph.core.store.ByteStore
import net.codesup.hardgraph.core.store.ByteStoreSession
import net.codesup.hardgraph.core.store.StorePartition
import net.codesup.hardgraph.mvstore.MVStoreByteStore
import net.codesup.hardgraph.core.store.SchemaPublicationMode
import net.codesup.hardgraph.core.store.VersionId
import net.codesup.hardgraph.core.store.readSchema
import net.codesup.hardgraph.timebill.model.*
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.io.TempDir

/** Exercises the standalone JPA unit, conversion and reopened Hardgraph model on public synthetic data. */
class TimebillMigrationTest {
    @TempDir lateinit var directory: Path

    @Test
    fun publishesAllEntitiesFromThreeRootsBeforeTheFirstWrite() {
        val path = directory.resolve("published.mv")
        val role = Role(VersionId(UUID.randomUUID()), "reviewer")
        val entities = listOf(Workspace::class, MailCertificate::class, InvoiceMailJob::class, Customer::class,
            InvoiceBuyer::class, InvoiceSeller::class, Project::class, Role::class, Task::class,
            Timesheet::class, TimesheetApproval::class, TimesheetBaseline::class, User::class)
        MVStoreByteStore(path).use { bytes ->
            val store = bytes.timebillStore(SchemaPublicationMode.Explicit)
            assertTrue(bytes.readSchema().classLayouts.isEmpty())
            store.publishSchema()
        }
        MVStoreByteStore(path).use { bytes ->
            val schema = bytes.readSchema()
            for (type in entities) assertNotNull(schema.latest(type.java.name), type.java.name)
            bytes.timebillStore(SchemaPublicationMode.Explicit).session().use { session ->
                assertEquals(role.id, session.put(role))
                session.commit()
            }
        }
        MVStoreByteStore(path).use { bytes ->
            bytes.timebillStore().session().use { session ->
                assertEquals(role, session.get(role.id, Role::class))
            }
        }
    }

    @Test
    fun defersRoleSetUntilTraversed() {
        val id = VersionId(UUID.randomUUID())
        val roles = setOf(Role(VersionId(UUID.randomUUID()), "owner"), Role(VersionId(UUID.randomUUID()), "reviewer"))
        val binary = BinaryValue(byteArrayOf())
        val user = User(id, id.objectId, id, "Example", "user@example.invalid", 1, roles, binary, binary)
        MVStoreByteStore(directory.resolve("roles.mv")).use { bytes ->
            val store = bytes.timebillStore()
            store.session().use { session ->
                session.put(user)
                session.commit()
            }
            val detached = store.session().use { it.get(id, User::class) }
            assertEquals(user.name, detached.name)
            assertFailsWith<IllegalStateException> { detached.roles.first() }
            store.session().use { session ->
                val loaded = session.get(id, User::class)
                assertEquals(id, session.put(loaded))
                assertEquals(roles, loaded.roles)
            }
        }
    }

    private fun seedWorkspace(shared: UUID) {
        val db = directory.resolve("tables")
        val properties = mapOf(
            "jakarta.persistence.jdbc.url" to "jdbc:h2:file:$db",
            "jakarta.persistence.jdbc.user" to "sa",
            "jakarta.persistence.jdbc.password" to "",
            "eclipselink.ddl-generation" to "create-tables",
        )
        Persistence.createEntityManagerFactory("timebill-fixture", properties).use { emf ->
            emf.runInTransaction { em ->
                val workspace = WorkspaceEntity().apply { id = shared }
                workspace.invoiceSeller.id = shared
                em.persist(workspace.invoiceSeller)
                em.persist(workspace)
                val task = TaskEntity().apply {
                    id = shared
                    this.workspace = workspace
                    key = "BUILD"
                    description = "Development"
                    unit = "hour"
                    rate = BigDecimal("99.50")
                }
                em.persist(task)
                val customer = CustomerEntity().apply {
                    id = UUID.randomUUID()
                    this.workspace = workspace
                    name = "Client"
                    address = AddressEmbeddable().apply {
                        company = "Client"
                        streetAddress = "One Street"
                        postalCode = "10100"
                        city = "Town"
                    }
                }
                em.persist(customer)
                val project = ProjectEntity().apply {
                    id = UUID.randomUUID()
                    this.customer = customer
                    defaultTask = task
                    name = "Project"
                    rate = task.rate
                    taxRate = BigDecimal.ZERO
                    timesheetEmail = ""
                    timesheetMailText = ""
                    timesheetMailCc = ""
                    timesheetMailBcc = ""
                    timesheetMailSubject = ""
                }
                em.persist(project)
                em.persist(TimesheetEntity().apply {
                    id = UUID.randomUUID()
                    this.project = project
                    year = 2026
                    monthInYear = 11
                    days.add(DayEmbeddable().apply {
                        dayInMonth = 1
                        totalMinutes = 75
                        this.task = task
                    })
                })
            }
        }
    }

    @Test
    fun comparesAllMappedPropertiesOfReopenedWorkspace() {
        val shared = UUID.randomUUID()
        seedWorkspace(shared)
        val source = directory.resolve("tables.mv.db")
        val destination = directory.resolve("graph.mv")
        migrateTimebill(source, destination)
        compareWorkspaceGraphs(source, destination)
    }

    @Test
    fun comparesWorkspacesInDevelopmentSnapshot() {
        val source = Path.of("local/tables.mv.db")
        val destination = Path.of("local/timebill.mv")
        assumeTrue(
            Files.isRegularFile(source) && Files.isRegularFile(destination),
            "Requires the local Timebill snapshot and migrated store",
        )
        compareWorkspaceGraphs(source, Files.copy(destination, directory.resolve("development.mv")))
    }

    @Test
    fun migratesSharedKeysAssociationsAndInlineDays() {
        val shared = UUID.randomUUID()
        seedWorkspace(shared)
        val source = directory.resolve("tables.mv.db")
        val destination = directory.resolve("graph.mv")
        assertEquals(6, migrateTimebill(source, destination))
        assertFailsWith<IllegalArgumentException> { migrateTimebill(source, destination) }
        MVStoreByteStore(destination).use { bytes ->
            val reads = mutableListOf<VersionId>()
            val counting = object : ByteStore by bytes {
                override fun session(): ByteStoreSession {
                    val delegate = bytes.session()
                    return object : ByteStoreSession by delegate {
                        override fun load(id: VersionId, partition: StorePartition) =
                            delegate.load(id, partition).also { if (partition == StorePartition.Objects) reads += id }
                    }
                }
            }
            val store = counting.timebillStore()
            val layoutId = store.classRegistry.layoutFor(Workspace::class).id
            store.session().use { session ->
                val workspace = session.findAllByLayout<Workspace>(layoutId).single().second
                assertTrue(reads.isEmpty(), "Unexpected reads before traversal: $reads")
                assertEquals(1, workspace.tasks.size)
                assertTrue(reads.isEmpty(), "Unexpected reads before traversal: $reads")
                assertEquals(workspace.id, session.put(workspace))
                assertTrue(reads.all { it == workspace.id }, "Unexpected reads while saving: $reads")
                reads.clear()
                val task = workspace.tasks.single()
                assertEquals(listOf(task.id), reads)
                assertEquals(shared, workspace.sourceId)
                assertEquals(workspace.sourceId, workspace.invoiceSeller.sourceId)
                assertNotEquals(workspace.id.objectId, workspace.invoiceSeller.id.objectId)
                assertEquals(listOf(task.id, workspace.invoiceSeller.id), reads)
                assertEquals(shared, task.sourceId)
                assertNotEquals(workspace.id.objectId, task.id.objectId)
                assertEquals(workspace.id, task.workspaceId)
                val customer = workspace.customers.single()
                assertEquals(customer.id, reads.last())
                val project = customer.projects.single()
                assertEquals(project.id, reads.last())
                val timesheet = project.timesheets.single()
                assertEquals(listOf(task.id, workspace.invoiceSeller.id, customer.id, project.id, timesheet.id), reads)
                val day = timesheet.days.single()
                assertSame(task, project.defaultTask)
                assertSame(task, day.task)
                assertEquals(75, day.totalMinutes)
            }
            bytes.session().use { session ->
                assertEquals(6, session.queryBytes(StorePartition.Objects) { _, _, _ -> true }.size)
            }
        }
    }
}
