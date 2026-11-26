/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.jta

import net.codesup.hardgraph.objectio.store.ByteStore
import net.codesup.hardgraph.objectio.store.ServerSession
import javax.transaction.xa.XAException
import javax.transaction.xa.XAResource
import javax.transaction.xa.Xid

internal class OnePhaseResource(
    private val store: ByteStore,
    private val session: ServerSession,
) : XAResource {
    private enum class State { NEW, ACTIVE, SUSPENDED, ENDED, FAILED, CLOSED }

    private var state = State.NEW
    private var branch: Xid? = null

    @Synchronized
    fun <T> access(action: (ServerSession) -> T): T {
        check(state == State.ACTIVE) { "The Hardgraph XA branch is no longer active" }
        return action(session)
    }

    @Synchronized
    override fun start(xid: Xid, flags: Int) {
        when (flags) {
            XAResource.TMNOFLAGS -> {
                if (state != State.NEW) fail(XAException.XAER_PROTO, "Hardgraph XA branch already started")
                branch = xid
            }
            XAResource.TMJOIN, XAResource.TMRESUME -> {
                requireBranch(xid)
                val expected = if (flags == XAResource.TMJOIN) State.ENDED else State.SUSPENDED
                if (state != expected) fail(XAException.XAER_PROTO, "Cannot associate Hardgraph XA branch")
            }
            else -> fail(XAException.XAER_INVAL, "Invalid XA start flag: $flags")
        }
        state = State.ACTIVE
    }

    @Synchronized
    override fun end(xid: Xid, flags: Int) {
        requireBranch(xid)
        if (state != State.ACTIVE) fail(XAException.XAER_PROTO, "Hardgraph XA branch is not active")
        state = when (flags) {
            XAResource.TMSUSPEND -> State.SUSPENDED
            XAResource.TMSUCCESS -> State.ENDED
            XAResource.TMFAIL -> State.FAILED
            else -> fail(XAException.XAER_INVAL, "Invalid XA end flag: $flags")
        }
    }

    @Synchronized
    override fun prepare(xid: Xid): Int {
        requireBranch(xid)
        rollback(xid)
        fail(XAException.XA_RBROLLBACK, "Hardgraph supports one-phase commit only")
    }

    @Synchronized
    override fun commit(xid: Xid, onePhase: Boolean) {
        requireBranch(xid)
        if (!onePhase) fail(XAException.XAER_PROTO, "Hardgraph supports one-phase commit only")
        if (state == State.FAILED) {
            rollback(xid)
            fail(XAException.XA_RBROLLBACK, "Hardgraph XA branch was marked failed")
        }
        if (state != State.ENDED) fail(XAException.XAER_PROTO, "Hardgraph XA branch has not ended")
        complete(session::commit)
    }

    @Synchronized
    override fun rollback(xid: Xid) {
        requireBranch(xid)
        complete(session::rollback)
    }

    @Synchronized
    fun close() {
        if (state == State.CLOSED) return
        session.close()
        state = State.CLOSED
    }

    private fun complete(action: () -> Unit) {
        try {
            action()
            close()
        } catch (failure: Exception) {
            runCatching { close() }.exceptionOrNull()?.let(failure::addSuppressed)
            throw XAException("Hardgraph transaction completion failed").apply {
                errorCode = XAException.XAER_RMERR
                initCause(failure)
            }
        }
    }

    private fun requireBranch(xid: Xid) {
        val current = branch
        if (state == State.CLOSED || current == null || current.formatId != xid.formatId ||
            !current.globalTransactionId.contentEquals(xid.globalTransactionId) ||
            !current.branchQualifier.contentEquals(xid.branchQualifier)
        ) {
            fail(XAException.XAER_NOTA, "Unknown Hardgraph XA branch")
        }
    }

    override fun isSameRM(other: XAResource?): Boolean = other is OnePhaseResource && other.store === store

    override fun recover(flag: Int): Array<Xid> {
        val scanFlags = XAResource.TMSTARTRSCAN or XAResource.TMENDRSCAN
        if ((flag and scanFlags.inv()) != 0) fail(XAException.XAER_INVAL, "Invalid XA recovery flag: $flag")
        return emptyArray()
    }

    override fun forget(xid: Xid) {
        fail(XAException.XAER_NOTA, "No recoverable Hardgraph XA branch")
    }

    override fun getTransactionTimeout(): Int = 0
    override fun setTransactionTimeout(seconds: Int): Boolean = false

    private fun fail(code: Int, message: String): Nothing =
        throw XAException(message).apply { errorCode = code }
}
