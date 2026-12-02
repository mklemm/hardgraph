/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.timebill

import com.kscs.timebill.persistence.entities.*
import com.arjuna.ats.internal.jta.transaction.arjunacore.TransactionSynchronizationRegistryImple
import net.codesup.hardgraph.jta.JtaObjectStore
import jdk.jfr.Recording
import jdk.jfr.consumer.RecordingFile
import jakarta.persistence.Persistence
import net.codesup.hardgraph.core.meta.ProviderId
import net.codesup.hardgraph.core.store.SchemaPublicationMode
import net.codesup.hardgraph.core.store.ObjectStore
import net.codesup.hardgraph.core.store.IndexKey
import net.codesup.hardgraph.core.store.VersionId
import net.codesup.hardgraph.core.store.objectStore

import net.codesup.hardgraph.mvstore.MVStoreByteStore
import net.codesup.hardgraph.timebill.model.Timesheet
import org.junit.jupiter.api.DynamicTest.dynamicTest
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.TestFactory
import org.junit.jupiter.api.io.TempDir
import java.math.BigDecimal
import java.nio.file.Files
import java.nio.file.Path
import java.time.YearMonth
import java.util.UUID
import kotlin.random.Random
import kotlin.system.measureNanoTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.measureTimedValue

/** File-backed comparisons over identical workspace aggregates with one timesheet per aggregate. */
@Tag("benchmark")
class TimebillBenchmark {
    @TempDir lateinit var directory: Path

    private val months = List(60) { YearMonth.of(2020, 1).plusMonths(it.toLong()) }
    private val querySize = 10_000
    private val probe = (0 until querySize).shuffled(Random(12345)).take(512)

    private enum class JpaSettings(val pageSizeBytes: Int?, val checkpointAfterBatch: Boolean, val expectedForcesPerBatch: Int?) {
        Original(pageSizeBytes = null, checkpointAfterBatch = false, expectedForcesPerBatch = null),
        Forced(pageSizeBytes = 16 * 1024, checkpointAfterBatch = true, expectedForcesPerBatch = 1),
        Unforced(pageSizeBytes = 16 * 1024, checkpointAfterBatch = false, expectedForcesPerBatch = 0),
    }

    private enum class HardgraphSettings(val forceOnCommit: Boolean, val expectedForcesPerBatch: Int?) {
        Original(forceOnCommit = true, expectedForcesPerBatch = null),
        Forced(forceOnCommit = true, expectedForcesPerBatch = 1),
        Unforced(forceOnCommit = false, expectedForcesPerBatch = 0),
    }

    @Test
    fun singlePhaseGraphInserts() {
        for (settings in listOf(HardgraphSettings.Forced, HardgraphSettings.Unforced)) {
            hardgraph(100_000, settings, directory.resolve("single-phase-$settings.mv"))
        }
    }

    @Test
    fun jtaSinglePhaseGraphInserts() {
        val count = 100_000
        val manager = com.arjuna.ats.jta.TransactionManager.transactionManager()
        for (settings in listOf(HardgraphSettings.Forced, HardgraphSettings.Unforced)) {
            val file = directory.resolve("jta-$settings.mv")
            MVStoreByteStore(file, 16 * 1024, settings.forceOnCommit).use { bytes ->
                val store = indexedTimebill(bytes)
                val resource = JtaObjectStore(store, manager, TransactionSynchronizationRegistryImple()).sessionResource()
                verifyForces(file, settings.expectedForcesPerBatch, count) {
                    insert("Hardgraph-JTA", count, { i -> graph(i).toTimebillWorkspace() }) { batch ->
                        manager.begin()
                        try {
                            resource { batch.forEach { put(it) } }
                        } catch (failure: Throwable) {
                            manager.rollback()
                            throw failure
                        }
                        manager.commit()
                    }
                }
                store.session().use { reader ->
                    assertEquals(count, months.sumOf { reader.lookupIndex("month", IndexKey.text(it.toString())).size })
                }
            }
        }
    }

    @TestFactory
    fun workloads() = listOf(1_000, querySize, 100_000).flatMap { count ->
        listOf(dynamicTest("JPA $count graphs") { jpa(count) }, dynamicTest("Hardgraph $count graphs") { hardgraph(count) })
    }

    @TestFactory
    fun workloadsWithoutCommitForce() = listOf(1_000, querySize, 100_000).flatMap { count ->
        listOf(
            dynamicTest("JPA $count graphs") { jpa(count) },
            dynamicTest("Hardgraph $count graphs") { hardgraph(count, HardgraphSettings.Unforced) },
        )
    }

    @TestFactory
    fun concurrentWorkloads() = listOf(1_000, querySize, 100_000).flatMap { count ->
        listOf(1, 10).flatMap { threads ->
            listOf(
                dynamicTest("JPA $count graphs $threads workers") {
                    BenchmarkWorkers(threads).use { jpa(count, file = directory.resolve("jpa-$count-$threads"), workers = it) }
                },
                dynamicTest("Hardgraph $count graphs $threads workers") {
                    BenchmarkWorkers(threads).use {
                        hardgraph(count, HardgraphSettings.Unforced, file = directory.resolve("hg-$count-$threads.mv"), workers = it)
                    }
                },
            )
        }
    }

    private fun id(kind: String, i: Int) = UUID.nameUUIDFromBytes("benchmark:$kind:$i".encodeToByteArray())

    private fun graph(i: Int): WorkspaceEntity {
        val root = WorkspaceEntity().apply {
            id = id("workspace", i)
            invoiceSeller.id = id
            slug = "workspace-$i"
        }
        val task = TaskEntity().apply {
            id = id("task", i)
            workspace = root
            key = "BUILD"
            description = "Development"
            unit = "hour"
            rate = BigDecimal("99.50")
        }
        val client = CustomerEntity().apply {
            id = id("customer", i)
            workspace = root
            name = "Customer $i"
            address = AddressEmbeddable().apply {
                company = "Customer $i"
                streetAddress = "Main Street"
                postalCode = "10100"
                city = "Town"
            }
        }
        val project = ProjectEntity().apply {
            id = id("project", i)
            customer = client
            name = "Project $i"
            defaultTask = task
            rate = task.rate
            taxRate = BigDecimal("0.19")
            timesheetEmail = ""
            timesheetMailText = ""
            timesheetMailCc = ""
            timesheetMailBcc = ""
            timesheetMailSubject = ""
        }
        val month = months[i % months.size]
        val sheet = TimesheetEntity().apply {
            id = id("sheet", i)
            this.project = project
            number = i + 1
            year = month.year
            monthInYear = month.monthValue
            repeat(4) { day ->
                days.add(DayEmbeddable().apply {
                    dayInMonth = day + 1
                    totalMinutes = 60 + day
                    remark = "Work day $day"
                    this.task = task
                })
            }
        }
        root.tasks.add(task)
        root.customers.add(client)
        client.projects.add(project)
        project.timesheets.add(sheet)
        return root
    }

    private data class InsertTimes(val firstBatch: Long, val remainingBatches: Long)

    private fun <T> insert(backend: String, count: Int, prepare: (Int) -> T, commit: (List<T>) -> Unit): InsertTimes {
        var first = 0L
        var remaining = 0L
        for (start in 0 until count step 100) {
            val batch = (start until minOf(start + 100, count)).map(prepare)
            val duration = measureNanoTime { commit(batch) }
            if (start == 0) first = duration else remaining += duration
        }
        report(backend, count, "insert", count, first + remaining)
        return InsertTimes(first, remaining)
    }

    private fun <T> insertWorkload(
        backend: String, count: Int, workers: BenchmarkWorkers?, prepare: (Int) -> T, commit: (List<T>) -> Unit,
    ) {
        if (workers == null) {
            insert(backend, count, prepare, commit)
            return
        }
        val (_, elapsed) = workers.run { worker ->
            for (start in worker * 100 until count step workers.count * 100) {
                val batch = (start until minOf(start + 100, count)).map(prepare)
                commit(batch)
            }
        }
        report("$backend-${workers.count}w", count, "insert-wall", count, elapsed)
    }

    private fun report(backend: String, count: Int, operation: String, operations: Int, nanos: Long) {
        println("TIMEBILL backend=$backend graphs=$count operation=$operation operations=$operations elapsedMs=${nanos / 1e6} usPerOp=${nanos / 1e3 / operations}")
    }

    private fun jpa(count: Int, settings: JpaSettings = JpaSettings.Original, file: Path = directory.resolve("jpa-$count"), workers: BenchmarkWorkers? = null) {
        val options = settings.pageSizeBytes?.let { ";PAGE_SIZE=$it" }.orEmpty()
        val properties = mapOf(
            "jakarta.persistence.jdbc.url" to "jdbc:h2:file:$file;WRITE_DELAY=0$options",
            "jakarta.persistence.jdbc.user" to "sa",
            "jakarta.persistence.jdbc.password" to "",
            "eclipselink.ddl-generation" to "create-tables",
        )
        Persistence.createEntityManagerFactory("timebill-fixture", properties).use { factory ->
            factory.runInTransaction { em ->
                em.createNativeQuery("""CREATE INDEX month_idx ON "Timesheet" ("year", "monthInYear")""").executeUpdate()
            }
            val dbFile = file.resolveSibling("${file.fileName}.mv.db")
            verifyForces(dbFile, settings.expectedForcesPerBatch, count) {
                insertWorkload("JPA", count, workers, ::graph) { batch ->
                    factory.runInTransaction { em -> batch.forEach(em::persist) }
                    if (settings.checkpointAfterBatch) factory.runInTransaction { em ->
                        em.createNativeQuery("CHECKPOINT SYNC").executeUpdate()
                    }
                }
            }
            factory.createEntityManager().use { em ->
                assertEquals(count.toLong(), em.createQuery("select count(t) from TimesheetEntity t", Long::class.javaObjectType).singleResult)
            }
            if (count == querySize) {
                factory.createEntityManager().use { em ->
                    val plan = em.createNativeQuery("""EXPLAIN SELECT "id" FROM "Timesheet" WHERE "year"=2020 AND "monthInYear"=1""").singleResult.toString()
                    check(plan.contains("month_idx", ignoreCase = true)) { plan }
                }
                val ids = List(count) { id("sheet", it) }
                queries("JPA", ids, workers,
                    monthPass = { order -> factory.createEntityManager().use { em ->
                        val query = em.createQuery("select t.id from TimesheetEntity t where t.year=:year and t.monthInYear=:month", UUID::class.java)
                        order.map { month -> query.setParameter("year", month.year).setParameter("month", month.monthValue).resultList }
                    } },
                    primaryPass = { keys -> factory.createEntityManager().use { em ->
                        keys.map { key ->
                            val sheet = em.find(TimesheetEntity::class.java, key)
                            sheet.number to sheet.days.sumOf { it.totalMinutes }
                        }
                    } })
            }
        }
    }

    private fun hardgraph(count: Int, settings: HardgraphSettings = HardgraphSettings.Original, file: Path = directory.resolve("hardgraph-$count.mv"), workers: BenchmarkWorkers? = null) {
        val sheetIds = if (count == querySize) arrayOfNulls<VersionId>(count) else null
        MVStoreByteStore(file, pageSplitSizeBytes = 16 * 1024, forceOnCommit = settings.forceOnCommit).use { bytes ->
            val store = indexedTimebill(bytes)
            verifyForces(file, settings.expectedForcesPerBatch, count) {
                insertWorkload("Hardgraph", count, workers, { i ->
                    graph(i).toTimebillWorkspace().also { root ->
                        if (sheetIds != null) sheetIds[i] = root.customers.single().projects.single().timesheets.single().id
                    }
                }) { batch -> writeGraphs(store, batch) }
            }
            val keys = months.associateWith { IndexKey.text(it.toString()) }
            store.session().use { session ->
                assertEquals(count, months.sumOf { session.lookupIndex("month", keys.getValue(it)).size })
            }
            if (count == querySize) {
                queries("Hardgraph", sheetIds!!.map { checkNotNull(it) }, workers,
                    monthPass = { order -> store.session().use { session ->
                        order.map { session.lookupIndex("month", keys.getValue(it)) }
                    } },
                    primaryPass = { probes -> store.session().use { session ->
                        probes.map { id ->
                            val sheet = session.get(id, Timesheet::class)
                            sheet.number to sheet.days.sumOf { it.totalMinutes }
                        }
                    } })
            }
        }
    }

    @Test
    fun lazyLoadingComparison() {
        val file = directory.resolve("lazy-comparison.mv")
        val ids = ArrayList<VersionId>(querySize)
        fun open() = MVStoreByteStore(file, pageSplitSizeBytes = 16 * 1024)
        open().use { bytes ->
            insertGraphs(indexedTimebill(bytes), querySize, "Hardgraph-shared-seed", ids)
        }
        val keys = months.associateWith { IndexKey.text(it.toString()) }
        repeat(6) { pair ->
            val order = if (pair % 2 == 0) listOf(false, true) else listOf(true, false)
            for (lazyReferences in order) open().use { bytes ->
                val store = benchmarkStore(bytes, lazyReferences = lazyReferences)
                val mode = if (lazyReferences) "lazy" else "eager"
                queries("Hardgraph-$mode-pair${pair + 1}", ids, null,
                    monthPass = { months -> store.session().use { session ->
                        months.map { session.lookupIndex("month", keys.getValue(it)) }
                    } },
                    primaryPass = { revisions -> store.session().use { session ->
                        revisions.map { id ->
                            val sheet = session.get(id, Timesheet::class)
                            sheet.number to sheet.days.sumOf { it.totalMinutes }
                        }
                    } })
            }
        }
    }

    @Test
    fun lazyLoadingMaterializedMonthComparison() {
        val file = directory.resolve("materialized-month.mv")
        fun open() = MVStoreByteStore(file, pageSplitSizeBytes = 16 * 1024)
        open().use { bytes ->
            insertGraphs(indexedTimebill(bytes), querySize, "Hardgraph-shared-seed", null)
        }
        val order = months.shuffled(Random(54321))
        val keys = order.map { IndexKey.text(it.toString()) }
        val counts = (0 until querySize).groupingBy { months[it % months.size] }.eachCount()
        val expected = order.map { month -> counts.getValue(month).let { it to it * 246 } }
        repeat(6) { pair ->
            val modes = if (pair % 2 == 0) listOf(false, true) else listOf(true, false)
            for (lazyReferences in modes) open().use { bytes ->
                val store = benchmarkStore(bytes, lazyReferences = lazyReferences)
                var elapsed = 0L
                repeat(4) { pass ->
                    val (totals, time) = measureTimedValue {
                        store.session().use { session ->
                            keys.map { key ->
                                val revisions = session.lookupIndex("month", key)
                                revisions.size to revisions.sumOf { id ->
                                    session.get(id, Timesheet::class).days.sumOf { it.totalMinutes }
                                }
                            }
                        }
                    }
                    assertEquals(expected, totals)
                    if (pass > 0) elapsed += time.inWholeNanoseconds
                }
                val mode = if (lazyReferences) "lazy" else "eager"
                report("Hardgraph-$mode-pair${pair + 1}", querySize, "materialized-month", 3 * keys.size, elapsed)
            }
        }
    }

    @Test
    fun lazyLoadingInsertComparison() {
        repeat(5) { pair ->
            val order = if (pair % 2 == 0) listOf(false, true) else listOf(true, false)
            for (lazyReferences in order) {
                val mode = if (lazyReferences) "lazy" else "eager"
                val file = directory.resolve("insert-$mode-${pair + 1}.mv")
                MVStoreByteStore(file, pageSplitSizeBytes = 16 * 1024).use { bytes ->
                    val store = indexedTimebill(bytes, lazyReferences = lazyReferences)
                    insertGraphs(store, querySize, "Hardgraph-$mode-pair${pair + 1}", null)
                    store.session().use { session ->
                        assertEquals(querySize, months.sumOf { session.lookupIndex("month", IndexKey.text(it.toString())).size })
                    }
                }
                Files.delete(file)
            }
        }
    }

    /** Counts forces on the database file during insertion, excluding schema setup and close. */
    private fun verifyForces(file: Path, expectedForcesPerBatch: Int?, count: Int, insert: () -> Unit) {
        if (expectedForcesPerBatch == null) return insert()
        val recordingFile = directory.resolve("forces.jfr")
        Recording().use { recording ->
            recording.enable("jdk.FileForce").withoutThreshold().withoutStackTrace()
            recording.start()
            insert()
            recording.stop()
            recording.dump(recordingFile)
        }
        val forces = RecordingFile.readAllEvents(recordingFile).count {
            it.eventType.name == "jdk.FileForce" && Files.isSameFile(file, Path.of(it.getString("path")))
        }
        println("FORCES file=${file.fileName} count=$forces")
        assertEquals(expectedForcesPerBatch * (count / 100), forces)
        Files.delete(recordingFile)
    }

    @Test
    fun matchedCommitForcePolicies() {
        fun compare(count: Int, settings: Pair<JpaSettings, HardgraphSettings>, jpaFirst: Boolean) {
            val (jpaSettings, hardgraphSettings) = settings
            println("COMPARISON graphs=$count forceOnCommit=${hardgraphSettings.forceOnCommit} jpaFirst=$jpaFirst")
            val sql = directory.resolve("matched-h2")
            val graph = directory.resolve("matched-hardgraph.mv")
            if (jpaFirst) jpa(count, jpaSettings, sql)
            hardgraph(count, hardgraphSettings, graph)
            if (!jpaFirst) jpa(count, jpaSettings, sql)
            Files.delete(graph)
            Files.delete(sql.resolveSibling("matched-h2.mv.db"))
        }
        val policies = listOf(
            JpaSettings.Unforced to HardgraphSettings.Unforced,
            JpaSettings.Forced to HardgraphSettings.Forced,
        )
        for (policy in policies) compare(5_000, policy, jpaFirst = true)
        for (policy in policies) compare(100_000, policy, jpaFirst = false)
        for (policy in policies.asReversed()) compare(100_000, policy, jpaFirst = true)
    }

    private val monthProvider = ProviderId("timebill.benchmark.month")

    private fun benchmarkStore(
        bytes: MVStoreByteStore, mode: SchemaPublicationMode = SchemaPublicationMode.Automatic,
        lazyReferences: Boolean = true,
    ): ObjectStore = bytes.objectStore(mode) {
        registerTimebillModel(lazyReferences = lazyReferences)
        type(ArrayList::class) {} // Concrete lists produced by the graph conversion.
        indexProvider(monthProvider, Timesheet::class, ProviderId("yyyy-MM")) {
            listOf(IndexKey.text(YearMonth.of(it.year, it.monthInYear).toString()))
        }
    }

    private fun indexedTimebill(
        bytes: MVStoreByteStore, publishSchema: Boolean = true, mode: SchemaPublicationMode? = null,
        lazyReferences: Boolean = true,
    ): ObjectStore {
        val store = benchmarkStore(bytes, mode ?: SchemaPublicationMode.Automatic, lazyReferences)
        if (publishSchema) store.publishSchema()
        store.createIndex("month", monthProvider)
        return store
    }

    private fun insertGraphs(store: ObjectStore, count: Int, label: String, ids: MutableList<VersionId>?): InsertTimes {
        return insert(label, count, { i ->
            graph(i).toTimebillWorkspace().also {
                ids?.add(it.customers.single().projects.single().timesheets.single().id)
            }
        }) { batch -> writeGraphs(store, batch) }
    }

    private fun writeGraphs(store: ObjectStore, batch: List<net.codesup.hardgraph.timebill.model.Workspace>) {
        store.session().use { session ->
            batch.forEach { session.put(it) }
            session.commit()
        }
    }

    @Test
    fun schemaPublicationTiming() {
        for (publish in listOf(true, false)) comparePublication(5_000, publish, 0)
        // Four adjacent pairs. Each mode runs first twice and second twice.
        for ((pair, first) in listOf(true, false, false, true).withIndex()) {
            for (publish in listOf(first, !first)) comparePublication(100_000, publish, pair)
        }
    }

    @Test
    fun explicitPublicationModeTiming() {
        val modes = SchemaPublicationMode.entries
        for (mode in modes) comparePublication(5_000, true, 0, mode)
        for (pair in 0 until 4) {
            for (mode in if (pair % 2 == 0) modes else modes.reversed()) comparePublication(100_000, true, pair, mode)
        }
    }

    private fun comparePublication(count: Int, publish: Boolean, pair: Int, mode: SchemaPublicationMode? = null) {
        val label = when {
            mode != null -> "${mode.name}-prepublished"
            publish -> "prepublished"
            else -> "on-demand"
        }
        val file = directory.resolve("$label-$pair-$count.mv")
        val start = System.nanoTime()
        MVStoreByteStore(file, pageSplitSizeBytes = 16 * 1024).use { bytes ->
            val store = indexedTimebill(bytes, publishSchema = publish, mode = mode)
            val setup = System.nanoTime() - start
            val timings = insertGraphs(store, count, label, null)
            val wall = System.nanoTime() - start
            report(label, count, "setup", 1, setup)
            report(label, count, "first-batch", 1, timings.firstBatch)
            report(label, count, "steady-batches", count / 100 - 1, timings.remainingBatches)
            report(label, count, "setup-plus-inserts", 1, setup + timings.firstBatch + timings.remainingBatches)
            report(label, count, "wall", 1, wall)
            store.session().use { session ->
                months.forEachIndexed { index, month ->
                    val expected = count / months.size + if (index < count % months.size) 1 else 0
                    assertEquals(expected, session.lookupIndex("month", IndexKey.text(month.toString())).size)
                }
            }
        }
        Files.delete(file)
    }

    @Test
    fun pageSplitTargets() {
        // Warm both paths before the two large trials, then reverse their order.
        for (count in listOf(querySize, 100_000)) {
            val sizes = if (count == querySize) listOf(16, 4) else listOf(16, 4, 4, 16)
            for ((trial, kib) in sizes.withIndex()) comparePages(count, kib, trial)
        }
    }

    private fun comparePages(count: Int, kib: Int, trial: Int) {
        val label = "Hardgraph-${kib}KiB-run$trial"
        val file = directory.resolve("$label-$count.mv")
        val ids = ArrayList<VersionId>(count)
        fun open() = MVStoreByteStore(file, pageSplitSizeBytes = kib * 1024)
        val layout = open().use { bytes ->
            val store = indexedTimebill(bytes)
            insertGraphs(store, count, label, ids)
            store.classRegistry.layoutFor(Timesheet::class).id
        }
        println("TIMEBILL backend=$label graphs=$count fileBytes=${Files.size(file)}")

        val order = months.shuffled(Random(54321))
        val keys = order.map { IndexKey.text(it.toString()) }
        val expected = ids.indices.groupBy({ months[it % months.size] }, ids::get)
        val indices = ids.indices.shuffled(Random(12345)).take(512)
        val probes = indices.map(ids::get)
        repeat(5) {
            open().use { bytes ->
                bytes.session().use { session ->
                    val (matches, time) = measureTimedValue { keys.map { session.lookupIndex("month", it) } }
                    report(label, count, "reopened-month", keys.size, time.inWholeNanoseconds)
                    order.forEachIndexed { i, month -> assertEquals(expected.getValue(month).sorted(), matches[i]) }
                }
            }
            open().use { bytes ->
                bytes.timebillStore().session().use { session ->
                    val (sheets, time) = measureTimedValue {
                        probes.map { id ->
                            val sheet = session.get(id, Timesheet::class)
                            sheet.number to sheet.days.sumOf { it.totalMinutes }
                        }
                    }
                    report(label, count, "reopened-primary", probes.size, time.inWholeNanoseconds)
                    assertEquals(indices.map { it + 1 to 246 }, sheets)
                }
            }
            open().use { bytes ->
                bytes.session().use { session ->
                    val (rows, time) = measureTimedValue { session.loadAllByLayout(layout) }
                    report(label, count, "reopened-layout-scan", 1, time.inWholeNanoseconds)
                    assertEquals(ids.sorted(), rows.map { it.first })
                }
            }
        }
        Files.delete(file)
    }

    private fun <K> queries(backend: String, ids: List<K>, workers: BenchmarkWorkers?, monthPass: (List<YearMonth>) -> List<List<K>>,
                            primaryPass: (List<K>) -> List<Pair<Int, Int>>) {
        val expected = ids.indices.groupBy({ months[it % months.size] }, { ids[it] })
        val width = workers?.count ?: 1
        val orders = List(width) { months.shuffled(Random(54321 + it)) }
        val indices = List(width) { worker ->
            if (worker == 0) probe else ids.indices.shuffled(Random(12345 + worker)).take(probe.size)
        }
        val keys = indices.map { it.map(ids::get) }
        fun <T> phase(action: (Int) -> T): Pair<List<T>, Long> {
            if (workers != null) return workers.run(action)
            val result: T
            val elapsed = measureNanoTime { result = action(0) }
            return listOf(result) to elapsed
        }
        var monthTime = 0L
        var primaryTime = 0L
        repeat(4) { pass ->
            val (matches, monthElapsed) = phase { monthPass(orders[it]) }
            for ((worker, buckets) in matches.withIndex()) {
                for ((i, month) in orders[worker].withIndex()) {
                    val wanted = expected.getValue(month)
                    assertEquals(wanted.size, buckets[i].size)
                    assertEquals(wanted.toSet(), buckets[i].toSet())
                }
            }
            val (sheets, primaryElapsed) = phase { primaryPass(keys[it]) }
            for ((worker, found) in sheets.withIndex()) {
                assertEquals(indices[worker].map { it + 1 to 246 }, found)
            }
            if (pass > 0) {
                monthTime += monthElapsed
                primaryTime += primaryElapsed
            }
        }
        val label = if (workers == null) backend else "$backend-${width}w"
        report(label, querySize, "month", width * 3 * months.size, monthTime)
        report(label, querySize, "primary", width * 3 * probe.size, primaryTime)
    }
}
