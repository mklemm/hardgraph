package com.kscs.timebill.persistence.entities

import com.kscs.timebill.model.*
import com.kscs.timebill.mail.MailCertificates
import kotlin.uuid.toKotlinUuid
import java.time.OffsetDateTime
import java.util.UUID

/** DER is authoritative; descriptive fields are derived on import and never edited separately. */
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

    fun snapshot() = MailCertificate(
        id.toKotlinUuid(), version, MailCertificates.describe(MailCertificates.decode(der), trustedAtImport),
        importedAt.toInstant().toString(), importedBy, sourceName, enabled
    )
}
