/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.test.wildfly

import jakarta.annotation.Resource
import jakarta.jms.ConnectionFactory
import jakarta.jms.JMSDestinationDefinition
import jakarta.jms.Queue
import jakarta.jms.TextMessage
import jakarta.servlet.annotation.WebServlet
import jakarta.servlet.http.HttpServlet
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import jakarta.transaction.*
import net.codesup.hardgraph.core.store.*
import net.codesup.hardgraph.jta.JtaObjectStore
import java.nio.file.Path
import java.util.UUID
import javax.transaction.xa.*

/** In-container test driver for WildFly-managed JTA and the Artemis XA resource adapter. */
@WebServlet(urlPatterns = ["/xa/*"], loadOnStartup = 1)
@JMSDestinationDefinition(name = "java:app/jms/receipts", interfaceName = "jakarta.jms.Queue", destinationName = "HardgraphReceipts")
class XaFixtureServlet : HttpServlet() {
    data class Receipt(val message: String)

    @field:Resource private lateinit var transaction: UserTransaction
    @field:Resource(lookup = "java:jboss/TransactionManager") private lateinit var manager: TransactionManager
    @field:Resource(lookup = "java:comp/TransactionSynchronizationRegistry") private lateinit var registry: TransactionSynchronizationRegistry
    @field:Resource(lookup = "java:/JmsXA") private lateinit var factory: ConnectionFactory
    @field:Resource(lookup = "java:app/jms/receipts") private lateinit var queue: Queue

    private lateinit var store: ObjectStore

    override fun init() {
        store = ObjectStoreBootstrap.open(Path.of(System.getProperty("jboss.server.data.dir"), "receipts.mv")) {
            referenceClass<Receipt>()
        }
    }

    override fun destroy() = store.close()

    override fun doGet(request: HttpServletRequest, response: HttpServletResponse) {
        val result = when (request.pathInfo) {
            "/ready" -> "ready"
            "/object" -> store.session().use { it.find(id(request), Receipt::class)?.message ?: "absent" }
            "/queue" -> inTransaction {
                factory.createContext().use { context ->
                    context.createBrowser(queue).use { browser ->
                        browser.enumeration.toList().map { (it as TextMessage).text }.sorted().joinToString(",")
                    }
                }
            }
            else -> return response.sendError(404)
        }
        response.writer.print(result)
    }

    override fun doPost(request: HttpServletRequest, response: HttpServletResponse) {
        val mode = request.pathInfo.removePrefix("/")
        require(mode in setOf("send", "send-jms-first", "veto", "reject-prepare", "consume", "abort-consume"))
        val id = id(request)
        val text = UUID.fromString(request.getParameter("message")).toString()
        val trace = mutableListOf<String>()
        val graph = JtaObjectStore(store, manager, registry) { resource ->
            object : XAResource by resource {
                override fun prepare(xid: Xid): Int {
                    if (mode == "reject-prepare") {
                        // A negative XA vote requires that this branch has already rolled back.
                        resource.rollback(xid)
                        trace.add("vote-rollback")
                        throw XAException(XAException.XA_RBROLLBACK)
                    }
                    return resource.prepare(xid).also {
                        check(it == XAResource.XA_OK)
                        trace.add("prepared")
                    }
                }
                override fun commit(xid: Xid, onePhase: Boolean) {
                    resource.commit(xid, onePhase)
                    trace.add(if (onePhase) "commit-1pc" else "commit-2pc")
                }
                override fun rollback(xid: Xid) {
                    resource.rollback(xid)
                    trace.add("rollback")
                }
            }
        }.sessionResource()
        try {
            inTransaction {
                if (mode == "send" || mode == "veto") graph.put(id, Receipt(text))
                factory.createContext().use { context ->
                    if (mode == "consume" || mode == "abort-consume") {
                        context.createConsumer(queue).use { consumer ->
                            val message = consumer.receive(5000) as? TextMessage ?: error("Expected queued receipt")
                            check(message.text == text)
                            trace.add(if (message.jmsRedelivered) "redelivery" else "delivery")
                        }
                    } else {
                        context.createProducer().send(queue, text)
                    }
                    if (mode != "send" && mode != "veto") graph.put(id, Receipt(text))
                    if (mode == "veto") graph.setRollbackOnly()
                    if (mode == "abort-consume") throw RejectedDelivery()
                }
            }
        } catch (_: RollbackException) {
            trace.add("rolled-back")
        } catch (_: RejectedDelivery) {
            trace.add("rolled-back")
        }
        response.writer.print(trace.joinToString(","))
    }

    private fun id(request: HttpServletRequest) = VersionId(
        UUID.fromString(request.getParameter("history")), UUID.fromString(request.getParameter("revision"))
    )

    private fun <T> inTransaction(action: () -> T): T {
        transaction.begin()
        try {
            val result = action()
            transaction.commit()
            return result
        } finally {
            if (transaction.status in setOf(Status.STATUS_ACTIVE, Status.STATUS_MARKED_ROLLBACK)) transaction.rollback()
        }
    }

    private class RejectedDelivery : RuntimeException()
}
