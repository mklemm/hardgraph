/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.timebill.model

import net.codesup.hardgraph.core.codecs.BinaryValue
import java.time.OffsetDateTime
import java.util.UUID
import net.codesup.hardgraph.core.store.VersionId
import net.codesup.hardgraph.core.meta.RevisionIdentifiable

/** Immutable Timebill record for MailCertificate. */
data class MailCertificate(
    override val id: VersionId,
    val sourceId: UUID,
    val version: Int,
    val workspace: Workspace,
    val der: BinaryValue,
    val fingerprint: String,
    val subject: String,
    val issuer: String,
    val emails: Set<String>,
    val validFrom: OffsetDateTime,
    val validUntil: OffsetDateTime,
    val importedAt: OffsetDateTime,
    val importedBy: String,
    val sourceName: String,
    val enabled: Boolean,
    val trustedAtImport: Boolean,
) : RevisionIdentifiable
