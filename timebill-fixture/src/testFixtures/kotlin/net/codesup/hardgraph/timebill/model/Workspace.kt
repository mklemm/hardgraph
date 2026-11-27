/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.timebill.model

import java.util.UUID
import net.codesup.hardgraph.objectio.store.VersionId
import net.codesup.hardgraph.objectio.meta.Identifiable

/** Immutable Timebill record for Workspace. */
data class Workspace(
    override val id: VersionId,
    val sourceId: UUID,
    val name: String,
    val slug: String,
    val mailSigningIdentity: String,
    val pdfSigningIdentity: String,
    val invoiceSeller: InvoiceSeller,
    val customers: List<Customer>,
    val tasks: List<Task>,
    val users: List<User>,
) : Identifiable
