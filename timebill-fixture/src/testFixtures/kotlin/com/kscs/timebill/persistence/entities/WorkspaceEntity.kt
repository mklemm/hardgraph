/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package com.kscs.timebill.persistence.entities

import java.util.UUID

/** Timebill field-access mapping for WorkspaceEntity. */
open class WorkspaceEntity {
    open lateinit var id: UUID
    open lateinit var name: String
    open lateinit var slug: String
    open lateinit var mailSigningIdentity: String
    open lateinit var pdfSigningIdentity: String
    open lateinit var invoiceSeller: InvoiceSellerEntity
    open lateinit var customers: MutableList<CustomerEntity>
    open lateinit var tasks: MutableList<TaskEntity>
    open lateinit var users: MutableList<UserEntity>

    init {
        id = UUID.randomUUID()
        name = "Timebill"
        slug = "timebill"
        mailSigningIdentity = ""
        pdfSigningIdentity = ""
        invoiceSeller = InvoiceSellerEntity()
        customers = mutableListOf()
        tasks = mutableListOf()
        users = mutableListOf()
    }
}
