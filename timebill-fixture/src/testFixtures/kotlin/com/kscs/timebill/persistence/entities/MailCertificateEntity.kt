/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package com.kscs.timebill.persistence.entities

import java.util.UUID
import java.time.OffsetDateTime

/** Timebill field-access mapping for MailCertificateEntity. */
open class MailCertificateEntity {
    open lateinit var id: UUID
    open var version: Int = 0
    open lateinit var workspace: WorkspaceEntity
    open lateinit var der: ByteArray
    open lateinit var fingerprint: String
    open lateinit var subject: String
    open lateinit var issuer: String
    open lateinit var emails: MutableSet<String>
    open lateinit var validFrom: OffsetDateTime
    open lateinit var validUntil: OffsetDateTime
    open lateinit var importedAt: OffsetDateTime
    open lateinit var importedBy: String
    open lateinit var sourceName: String
    open var enabled: Boolean = true
    open var trustedAtImport: Boolean = false

    init {
        id = UUID.randomUUID()
        emails = linkedSetOf()
    }
}
