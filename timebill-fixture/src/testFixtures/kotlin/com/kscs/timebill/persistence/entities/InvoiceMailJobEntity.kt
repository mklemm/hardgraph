/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package com.kscs.timebill.persistence.entities

import java.util.UUID
import java.time.OffsetDateTime
import com.kscs.timebill.model.InvoiceMailState

/** Timebill field-access mapping for InvoiceMailJobEntity. */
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
}
