/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.timebill.model

import java.net.URI
import java.util.UUID
import net.codesup.hardgraph.core.store.VersionId
import net.codesup.hardgraph.core.meta.RevisionIdentifiable

/** Immutable Timebill record for InvoiceSeller. */
data class InvoiceSeller(
    override val id: VersionId,
    val sourceId: UUID,
    val version: Int,
    val name: String,
    val longName: String,
    val logoUri: URI,
    val webAddress: URI,
    val signatureUri: URI,
    val mailFooterHtml: String,
    val mailFooterText: String,
    val street: String,
    val postalCode: String,
    val city: String,
    val countryCode: String,
    val vatId: String,
    val contactName: String,
    val contactTitle: String,
    val phone: String,
    val email: String,
    val electronicAddress: String,
    val electronicAddressScheme: String,
    val iban: String,
    val bankName: String,
    val bic: String,
    val paymentTerms: String,
    val paymentDays: Int,
) : RevisionIdentifiable
