/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package com.kscs.timebill.persistence.entities

import java.util.UUID

/** Timebill field-access mapping for CustomerEntity. */
open class CustomerEntity {
    open lateinit var id: UUID
    open lateinit var workspace: WorkspaceEntity
    open var number: Int = 0
    open lateinit var name: String
    open var invoiceBuyer: InvoiceBuyerEntity? = null
    open lateinit var invoiceEmail: String
    open lateinit var invoiceMailText: String
    open lateinit var invoiceMailCc: String
    open lateinit var invoiceMailBcc: String
    open lateinit var invoiceMailSubject: String
    open lateinit var address: AddressEmbeddable
    open lateinit var projects: MutableList<ProjectEntity>

    init {
        invoiceEmail = ""
        invoiceMailText = ""
        invoiceMailCc = ""
        invoiceMailBcc = ""
        invoiceMailSubject = "Rechnung {invoiceId}"
        projects = mutableListOf()
    }
}
