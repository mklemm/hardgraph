/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.example

import jakarta.annotation.Resource
import jakarta.transaction.TransactionManager
import jakarta.transaction.TransactionSynchronizationRegistry
import net.codesup.hardgraph.jta.*
import java.nio.file.Path

/** Binds the browser store to the Jakarta container transaction manager. */
abstract class TimebillStoreAccess : TimebillBrowserStore() {
    @field:Resource(lookup = "java:appserver/TransactionManager")
    private lateinit var manager: TransactionManager
    @field:Resource(lookup = "java:comp/TransactionSynchronizationRegistry")
    private lateinit var transactions: TransactionSynchronizationRegistry
    private lateinit var facade: JtaSession

    protected open fun openStore() {
        openStore(Path.of(System.getProperty("hardgraph.file", "timebill-demo.mv")))
        try {
            facade = JtaObjectStore(objectStore(), manager, transactions).sessionResource()
        } catch (failure: Throwable) {
            closeStore()
            throw failure
        }
    }

    open fun session() = facade
}
