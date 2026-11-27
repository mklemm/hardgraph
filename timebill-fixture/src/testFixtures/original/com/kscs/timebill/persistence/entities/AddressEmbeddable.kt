package com.kscs.timebill.persistence.entities

import com.kscs.timebill.model.Address

open class AddressEmbeddable {
    open lateinit var company: String
    open var department: String? = null
    open var person: String? = null
    open lateinit var streetAddress: String
    open lateinit var postalCode: String
    open lateinit var city: String

    fun snapshot() = Address(
        company,
        department,
        person,
        streetAddress,
        postalCode,
        city,
    )
}
