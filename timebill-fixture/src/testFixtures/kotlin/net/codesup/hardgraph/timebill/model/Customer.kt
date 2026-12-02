/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.timebill.model

import java.util.UUID
import net.codesup.hardgraph.core.store.VersionId
import net.codesup.hardgraph.core.meta.RevisionIdentifiable

/** Immutable Timebill record for Customer. */
data class Customer(
    override val id: VersionId,
    val sourceId: UUID,
    val workspaceId: VersionId,
    val number: Int,
    val name: String,
    val invoiceBuyer: InvoiceBuyer?,
    val invoiceEmail: String,
    val invoiceMailText: String,
    val invoiceMailCc: String,
    val invoiceMailBcc: String,
    val invoiceMailSubject: String,
    val address: Address,
    val projects: List<Project>,
) : RevisionIdentifiable
