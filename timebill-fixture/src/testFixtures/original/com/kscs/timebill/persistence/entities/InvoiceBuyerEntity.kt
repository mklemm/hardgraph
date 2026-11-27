package com.kscs.timebill.persistence.entities

import com.kscs.timebill.model.*
import kotlin.uuid.toKotlinUuid
import java.util.UUID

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

    fun snapshot(): InvoiceBuyer = InvoiceBuyer(
        countryCode = countryCode,
        electronicAddress = electronicAddress,
        electronicAddressScheme = electronicAddressScheme,
        reference = reference,
        id = id.toKotlinUuid(), version = version
    )
}
