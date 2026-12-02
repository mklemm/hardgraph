/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.timebill.model

import java.util.UUID
import net.codesup.hardgraph.core.store.VersionId
import net.codesup.hardgraph.core.meta.RevisionIdentifiable

/** Immutable Timebill record for InvoiceBuyer. */
data class InvoiceBuyer(
    override val id: VersionId,
    val sourceId: UUID,
    val version: Int,
    val countryCode: String,
    val electronicAddress: String,
    val electronicAddressScheme: String,
    val reference: String,
) : RevisionIdentifiable
