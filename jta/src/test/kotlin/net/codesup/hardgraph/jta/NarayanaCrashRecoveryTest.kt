/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.jta

import com.arjuna.ats.arjuna.AtomicAction
import com.arjuna.ats.arjuna.common.Uid
import com.arjuna.ats.arjuna.common.arjPropertyManager
import com.arjuna.ats.arjuna.common.recoveryPropertyManager
import com.arjuna.ats.arjuna.objectstore.StoreManager
import com.arjuna.ats.arjuna.recovery.RecoveryManager
import com.arjuna.ats.internal.jta.recovery.arjunacore.XARecoveryModule
import com.arjuna.ats.internal.jta.resources.arjunacore.XAResourceRecord
import com.arjuna.ats.internal.jta.resources.arjunacore.XAResourceRecordWrappingPlugin
import com.arjuna.ats.internal.jta.transaction.arjunacore.TransactionSynchronizationRegistryImple
import com.arjuna.ats.internal.jta.transaction.arjunacore.TransactionImple
import com.arjuna.ats.jta.common.jtaPropertyManager
import com.arjuna.ats.jta.recovery.XAResourceRecoveryHelper
import net.codesup.hardgraph.core.store.*
import net.codesup.hardgraph.mvstore.MVStoreByteStore
import org.jboss.tm.XAResourceWrapper
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.transaction.xa.XAResource
import javax.transaction.xa.Xid
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.*

/** Exercises coordinator crashes on both sides of the durable commit decision, with recovery in a fresh JVM. */
class NarayanaCrashRecoveryTest {
    @TempDir lateinit var directory: Path

    data class Receipt(val number: Int)

    // A container supplies stable names on both enlistment and recovery handles. This lets Narayana
    // retire the log record for an already committed branch once that resource has been scanned.
    private open class Named(private val name: String, private val delegate: XAResource) :
        XAResourceWrapper, XAResource by delegate {
        override fun getResource() = delegate
        override fun getJndiName() = name
        override fun getProductName() = "Hardgraph"
        override fun getProductVersion() = "test"
        override fun isSameRM(other: XAResource?) = delegate.isSameRM((other as? Named)?.resource ?: other)
    }

    private enum class Window { BeforeDecision, BetweenCommits }

    companion object {
        private val names = listOf("first", "second")
        private val id = VersionId(UUID(0, 17), UUID(0x7000, Long.MIN_VALUE))

        @JvmStatic fun main(args: Array<String>) {
            val window = Window.valueOf(args[1])
            val node = "hardgraph-test"
            arjPropertyManager.getCoreEnvironmentBean().nodeIdentifier = node
            arjPropertyManager.getCoordinatorEnvironmentBean().isAsyncPrepare = false
            jtaPropertyManager.getJTAEnvironmentBean().xaRecoveryNodes = listOf(node)
            // The coordinator JVM is already dead; shorten the orphan observation interval for this test.
            jtaPropertyManager.getJTAEnvironmentBean().orphanSafetyInterval = 500
            arjPropertyManager.getCoordinatorEnvironmentBean().isAsyncCommit = false
            jtaPropertyManager.getJTAEnvironmentBean().xaResourceRecordWrappingPlugin =
                object : XAResourceRecordWrappingPlugin {
                    override fun transcribeWrapperData(record: XAResourceRecord) {
                        record.jndiName = (record.value() as Named).jndiName
                    }
                    override fun getEISName(resource: XAResource): Int = names.indexOf((resource as Named).jndiName) + 1
                    override fun getEISName(eisName: Int): String = names[eisName - 1]
                }
            MVStoreByteStore(Path.of("first.mv")).use { first ->
                MVStoreByteStore(Path.of("second.mv")).use { second ->
                    val stores = listOf(first, second)
                    when (args[0]) {
                        "crash" -> crashDuringCommit(stores, window)
                        "recover" -> replay(stores, window)
                        else -> error("Unexpected mode")
                    }
                }
            }
        }

        private fun crashDuringCommit(stores: List<MVStoreByteStore>, window: Window) {
            val manager = com.arjuna.ats.jta.TransactionManager.transactionManager()
            manager.begin()
            val uid = (manager.transaction as TransactionImple).get_uid()
            Path.of("transaction.uid").writeText(uid.toString())
            var prepared = 0
            var delivered = 0
            for ((index, bytes) in stores.withIndex()) {
                val store = bytes.objectStore { referenceClass<Receipt>() }
                val jta = JtaObjectStore(store, manager, TransactionSynchronizationRegistryImple()) { resource ->
                    object : Named(names[index], resource) {
                        override fun prepare(xid: Xid): Int {
                            val vote = resource.prepare(xid)
                            check(vote == XAResource.XA_OK)
                            prepared++
                            if (window == Window.BeforeDecision && prepared == stores.size) {
                                // Both stores have forced prepare. The last vote has yet to reach Narayana.
                                check(StoreManager.getRecoveryStore().read_committed(uid, AtomicAction().type()) == null)
                                Runtime.getRuntime().halt(37)
                            }
                            return vote
                        }

                        override fun commit(xid: Xid, onePhase: Boolean) {
                            check(!onePhase)
                            if (window == Window.BetweenCommits && delivered == 1) {
                                check(StoreManager.getRecoveryStore().read_committed(uid, AtomicAction().type()) != null)
                                Runtime.getRuntime().halt(37)
                            }
                            resource.commit(xid, false)
                            delivered++
                        }
                    }
                }
                jta.currentSession().put(id, Receipt(index))
            }
            manager.commit()
            error("Expected coordinator crash")
        }

        private fun replay(stores: List<MVStoreByteStore>, window: Window) {
            val uid = Uid(Path.of("transaction.uid").readText())
            val log = StoreManager.getRecoveryStore()
            val type = AtomicAction().type()
            val commit = window == Window.BetweenCommits
            check((log.read_committed(uid, type) != null) == commit)
            val branches = stores.map { it.preparedBranches() }
            check(branches.map { it.size }.sorted() == if (commit) listOf(0, 1) else listOf(1, 1))
            for (store in stores) store.session().use {
                check((it.probeType(id) != null) == store.preparedBranches().isEmpty())
            }
            recoveryPropertyManager.getRecoveryEnvironmentBean().recoveryBackoffPeriod = 1
            val manager = RecoveryManager.manager(RecoveryManager.DIRECT_MANAGEMENT)
            try {
                val rolledBack = mutableSetOf<Pair<Int, PreparedBranchId>>()
                val resources = stores.mapIndexed { index, store ->
                    val resource = store.recoveryResource()
                    object : Named(names[index], resource) {
                        override fun rollback(xid: Xid) {
                            resource.rollback(xid)
                            rolledBack.add(index to PreparedBranchId(xid.formatId, xid.globalTransactionId, xid.branchQualifier))
                        }
                    }
                }
                manager.modules.filterIsInstance<XARecoveryModule>().single().addXAResourceRecoveryHelper(
                    object : XAResourceRecoveryHelper {
                        override fun initialise(parameters: String?) = true
                        override fun getXAResources(): Array<XAResource> = resources.toTypedArray()
                    })
                manager.scan()
                val expectedRollbacks = branches.flatMapIndexed { index, ids -> ids.map { index to it } }.toSet()
                check(rolledBack == if (commit) emptySet() else expectedRollbacks) { "Unexpected XA rollbacks: $rolledBack" }
                check(log.read_committed(uid, type) == null) { "Coordinator still has pending work" }
                for ((index, bytes) in stores.withIndex()) {
                    check(bytes.preparedBranches().isEmpty())
                    if (commit) bytes.objectStore().session().use { check(it.get(id, Receipt::class) == Receipt(index)) }
                    else bytes.session().use { check(it.probeType(id) == null) }
                }
            } finally {
                manager.terminate()
            }
        }
    }

    @Test fun completesSecondBranchFromCoordinatorLog() = runScenario(Window.BetweenCommits)

    @Test fun rollsBackBothPreparedBranchesWithoutCoordinatorDecision() {
        runScenario(Window.BeforeDecision)
        for (name in names) MVStoreByteStore(directory.resolve("$name.mv")).use { bytes ->
            check(bytes.preparedBranches().isEmpty())
            bytes.session().use { check(it.probeType(id) == null) }
        }
    }

    private fun runScenario(window: Window) {
        for ((mode, expected) in listOf("crash" to 37, "recover" to 0)) {
            val log = directory.resolve("$mode.log").toFile()
            val process = ProcessBuilder(Path.of(System.getProperty("java.home"), "bin/java").toString(),
                "-cp", System.getProperty("hardgraph.crashTestClasspath"), javaClass.name, mode, window.name)
                .directory(directory.toFile()).redirectErrorStream(true).redirectOutput(log).start()
            try {
                assertTrue(process.waitFor(50, TimeUnit.SECONDS), log.readText())
                assertEquals(expected, process.exitValue(), log.readText())
            } finally {
                if (process.isAlive) process.destroyForcibly().waitFor()
            }
        }
    }
}
