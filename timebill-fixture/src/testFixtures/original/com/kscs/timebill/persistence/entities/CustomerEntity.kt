package com.kscs.timebill.persistence.entities

import com.kscs.timebill.model.*
import kotlin.uuid.toKotlinUuid
import java.util.UUID

/** JVM-only, XML-mapped entities. The shared API model stays immutable. */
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
        invoiceMailSubject = DEFAULT_INVOICE_MAIL_SUBJECT
        projects = mutableListOf()
    }

    fun snapshot() = Customer(
        id.toKotlinUuid(), number, name,
        address.snapshot(),
        projects.sortedBy { it.name }.map { it.snapshot() }, invoiceEmail, invoiceMailText, (invoiceBuyer?.snapshot() ?: InvoiceBuyer()), invoiceMailCc, invoiceMailBcc, invoiceMailSubject
    )
}
