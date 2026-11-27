package com.kscs.timebill.persistence.entities

import com.kscs.timebill.model.InvoiceMailActivity
import com.kscs.timebill.model.InvoiceMailState
import java.time.OffsetDateTime
import java.util.UUID
import kotlin.uuid.toKotlinUuid

open class InvoiceMailJobEntity {
    open lateinit var id: UUID
    open lateinit var workspaceId: UUID
    open lateinit var requestedBy: UUID
    open lateinit var invoiceNumber: String
    open lateinit var requestDigest: String
    open lateinit var createdAt: OffsetDateTime
    open lateinit var state: InvoiceMailState
    open var payload: String? = null
    open var reviewedPdf: ByteArray? = null

    fun activity() = InvoiceMailActivity(id.toKotlinUuid(), invoiceNumber, state)
}
