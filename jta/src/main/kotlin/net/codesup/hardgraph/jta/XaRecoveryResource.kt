/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.jta

import net.codesup.hardgraph.core.store.ByteStore
import net.codesup.hardgraph.core.store.PreparedBranchId
import net.codesup.hardgraph.core.store.RecoverableByteStore
import javax.transaction.xa.XAException
import javax.transaction.xa.XAResource
import javax.transaction.xa.Xid

/** Creates a coordinator recovery handle for this open store. No application model or ambient transaction is required. */
fun RecoverableByteStore.recoveryResource(): XAResource = XaRecoveryResource(this)

internal open class XaRecoveryResource(protected val store: ByteStore) : XAResource {
    private var scanning = false

    @Synchronized
    override fun recover(flag: Int): Array<Xid> {
        val start = flag and XAResource.TMSTARTRSCAN != 0
        val end = flag and XAResource.TMENDRSCAN != 0
        if (flag and (XAResource.TMSTARTRSCAN or XAResource.TMENDRSCAN).inv() != 0)
            fail(XAException.XAER_INVAL, "Invalid XA recovery flags")
        if (!start && !scanning) fail(XAException.XAER_PROTO, "No recovery scan in progress")
        val result = if (start) storage {
            (store as? RecoverableByteStore)?.preparedBranches().orEmpty().map { StoredXid(it) }.toTypedArray<Xid>()
        } else emptyArray()
        scanning = !end
        return result
    }

    override fun commit(xid: Xid, onePhase: Boolean) {
        if (onePhase) fail(XAException.XAER_PROTO, "One-phase commit requires an enlisted session")
        resolve(xid, true)
    }

    override fun rollback(xid: Xid) = resolve(xid, false)

    private fun resolve(xid: Xid, commit: Boolean) {
        val id = xid.branchId()
        val backend = store as? RecoverableByteStore ?: fail(XAException.XAER_NOTA, "Unknown branch")
        val found = storage { if (commit) backend.commitPrepared(id) else backend.rollbackPrepared(id) }
        if (!found) fail(XAException.XAER_NOTA, "Unknown prepared branch $id")
    }

    override fun start(xid: Xid, flags: Int): Unit = fail(XAException.XAER_PROTO, "Recovery handle")
    override fun end(xid: Xid, flags: Int): Unit = fail(XAException.XAER_PROTO, "Recovery handle")
    override fun prepare(xid: Xid): Int = fail(XAException.XAER_PROTO, "Recovery handle")
    override fun forget(xid: Xid): Unit = fail(XAException.XAER_NOTA, "No heuristic decision")
    override fun isSameRM(other: XAResource?) = other is XaRecoveryResource && other.store === store
    override fun getTransactionTimeout() = 0
    override fun setTransactionTimeout(seconds: Int) = false

    protected fun Xid.branchId(): PreparedBranchId = try {
        PreparedBranchId(formatId, globalTransactionId, branchQualifier)
    } catch (invalid: IllegalArgumentException) {
        fail(XAException.XAER_INVAL, "Invalid branch identifier", invalid)
    }

    protected fun <T> storage(action: () -> T): T = try {
        action()
    } catch (failure: Exception) {
        fail(XAException.XAER_RMERR, "Hardgraph transaction operation failed", failure)
    }

    protected fun fail(code: Int, message: String, cause: Throwable? = null): Nothing =
        throw XAException(message).apply {
            errorCode = code
            initCause(cause)
        }

    private data class StoredXid(val id: PreparedBranchId) : Xid {
        override fun getFormatId() = id.formatId
        override fun getGlobalTransactionId() = id.globalId
        override fun getBranchQualifier() = id.branchQualifier
    }
}
