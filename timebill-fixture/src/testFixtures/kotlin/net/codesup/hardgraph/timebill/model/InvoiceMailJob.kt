/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.timebill.model

import java.util.UUID
import java.time.OffsetDateTime
import com.kscs.timebill.model.InvoiceMailState
import net.codesup.hardgraph.core.codecs.BinaryValue
import net.codesup.hardgraph.core.store.VersionId
import net.codesup.hardgraph.core.meta.RevisionIdentifiable

/** Immutable Timebill record for InvoiceMailJob. */
data class InvoiceMailJob(
    override val id: VersionId,
    val sourceId: UUID,
    val workspaceId: UUID,
    val requestedBy: UUID,
    val invoiceNumber: String,
    val requestDigest: String,
    val createdAt: OffsetDateTime,
    val state: InvoiceMailState,
    val payload: String?,
    val reviewedPdf: BinaryValue?,
) : RevisionIdentifiable
