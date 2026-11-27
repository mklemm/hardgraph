package com.kscs.timebill.persistence.entities

import java.util.UUID
import com.kscs.timebill.model.Workspace
import kotlin.uuid.toKotlinUuid

/** Persistence aggregate; its immutable snapshot is navigable only from parent to child. */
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

    fun snapshot() = Workspace(
        id.toKotlinUuid(), name,
        customers.sortedBy { it.name }.map { it.snapshot() },
        tasks.sortedBy { it.key }.map { it.snapshot() },
        invoiceSeller.snapshot(),
        users.sortedBy { it.email }.map { it.snapshot() }, slug
    )
}
