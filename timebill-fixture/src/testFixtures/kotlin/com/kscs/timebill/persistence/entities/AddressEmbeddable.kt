/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package com.kscs.timebill.persistence.entities


/** Timebill field-access mapping for AddressEmbeddable. */
open class AddressEmbeddable {
    open lateinit var company: String
    open var department: String? = null
    open var person: String? = null
    open lateinit var streetAddress: String
    open lateinit var postalCode: String
    open lateinit var city: String
}
