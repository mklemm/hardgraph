/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package com.kscs.timebill.persistence.entities

import java.util.UUID
import java.time.OffsetDateTime

/** Timebill field-access mapping for TimesheetApprovalEntity. */
open class TimesheetApprovalEntity {
    open lateinit var id: UUID
    open lateinit var timesheetBaseline: TimesheetBaselineEntity
    open var isApproved: Boolean = false
    open var rejectionReason: String? = null
    open lateinit var timestamp: OffsetDateTime
    open lateinit var digest: ByteArray
    open lateinit var signedPdf: ByteArray
    open lateinit var user: UserEntity
    open lateinit var role: String
    open lateinit var userName: String
    open lateinit var userEmail: String

    init {
        id = UUID.randomUUID()
        timestamp = OffsetDateTime.now(java.time.ZoneOffset.UTC)
    }
}
