/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.jta

import net.codesup.hardgraph.core.store.ByteStore
import net.codesup.hardgraph.core.store.RecoverableByteStore
import net.codesup.hardgraph.core.store.RevisionConflictException
import net.codesup.hardgraph.core.store.ServerSession
import javax.transaction.xa.XAException
import javax.transaction.xa.XAResource
import javax.transaction.xa.Xid

internal class EnlistedResource(
    store: ByteStore,
    private val session: ServerSession,
) : XaRecoveryResource(store) {
    private enum class State { NEW, ACTIVE, SUSPENDED, ENDED, PREPARED, FAILED, CLOSED }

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
        if (state == State.FAILED || (state == State.ENDED && store !is RecoverableByteStore)) {
            rollback(xid)
            fail(XAException.XA_RBROLLBACK, "Branch cannot prepare")
        }
        if (state != State.ENDED) fail(XAException.XAER_PROTO, "Branch has not ended")
        val id = xid.branchId()
        val prepared = try {
            session.prepare(id)
        } catch (failure: Exception) {
            state = State.CLOSED
            val backend = store as RecoverableByteStore
            val rolledBack = try {
                id !in backend.preparedBranches()
            } catch (scanFailure: Exception) {
                failure.addSuppressed(scanFailure)
                false
            }
            val code = if (rolledBack) XAException.XA_RBROLLBACK else XAException.XAER_RMERR
            fail(code, "Hardgraph prepare failed", failure)
        }
        state = if (prepared) State.PREPARED else State.CLOSED
        return if (prepared) XAResource.XA_OK else XAResource.XA_RDONLY
    }

    @Synchronized
    override fun commit(xid: Xid, onePhase: Boolean) {
        if (!onePhase) {
            if (matches(xid) && state != State.PREPARED && state != State.CLOSED)
                fail(XAException.XAER_PROTO, "Branch has not prepared")
            super.commit(xid, false)
            if (matches(xid)) state = State.CLOSED
            return
        }
        requireBranch(xid)
        if (state == State.FAILED) {
            rollback(xid)
            fail(XAException.XA_RBROLLBACK, "Hardgraph XA branch was marked failed")
        }
        if (state != State.ENDED) fail(XAException.XAER_PROTO, "Hardgraph XA branch has not ended")
        complete(session::commit)
    }

    @Synchronized
    override fun rollback(xid: Xid) {
        if (!matches(xid) || state == State.PREPARED || state == State.CLOSED) {
            super.rollback(xid)
            if (matches(xid)) state = State.CLOSED
        } else {
            complete(session::rollback)
        }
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
                errorCode = if (failure is RevisionConflictException) XAException.XA_RBROLLBACK else XAException.XAER_RMERR
                initCause(failure)
            }
        }
    }

    private fun requireBranch(xid: Xid) {
        if (state == State.CLOSED || !matches(xid)) fail(XAException.XAER_NOTA, "Unknown Hardgraph XA branch")
    }

    private fun matches(xid: Xid): Boolean {
        val current = branch ?: return false
        return current.formatId == xid.formatId &&
            current.globalTransactionId.contentEquals(xid.globalTransactionId) &&
            current.branchQualifier.contentEquals(xid.branchQualifier)
    }
}
