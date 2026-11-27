/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package com.kscs.timebill.persistence.entities

import java.util.UUID

/** Timebill field-access mapping for InvoiceBuyerEntity. */
open class InvoiceBuyerEntity {
    open lateinit var id: UUID
    open var version: Int = 0
    open lateinit var countryCode: String
    open lateinit var electronicAddress: String
    open lateinit var electronicAddressScheme: String
    open lateinit var reference: String

    init {
        countryCode = ""
        electronicAddress = ""
        electronicAddressScheme = "EM"
        reference = ""
    }
}
