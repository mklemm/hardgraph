package com.kscs.timebill.persistence.entities

import com.kscs.timebill.model.*
import kotlin.uuid.toKotlinUuid
import java.util.UUID
import java.net.URI

/** Owned one-to-one invoice profiles, mapped to separate relational tables. */
open class InvoiceSellerEntity {
    open lateinit var id: UUID
    open var version: Int = 0
    open lateinit var name: String
    open lateinit var longName: String
    open lateinit var logoUri: URI
    open lateinit var webAddress: URI
    open lateinit var signatureUri: URI
    open lateinit var mailFooterHtml: String
    open lateinit var mailFooterText: String
    open lateinit var street: String
    open lateinit var postalCode: String
    open lateinit var city: String
    open lateinit var countryCode: String
    open lateinit var vatId: String
    open lateinit var contactName: String
    open lateinit var contactTitle: String
    open lateinit var phone: String
    open lateinit var email: String
    open lateinit var electronicAddress: String
    open lateinit var electronicAddressScheme: String
    open lateinit var iban: String
    open lateinit var bankName: String
    open lateinit var bic: String
    open lateinit var paymentTerms: String
    open var paymentDays: Int = 30

    init {
        id = UUID.randomUUID()
        name = ""
        longName = ""
        logoUri = URI("Logo%20v2.2.svg")
        webAddress = URI("")
        signatureUri = URI("")
        mailFooterHtml = ""
        mailFooterText = ""
        street = ""
        postalCode = ""
        city = ""
        countryCode = ""
        vatId = ""
        contactName = ""
        contactTitle = ""
        phone = ""
        email = ""
        electronicAddress = ""
        electronicAddressScheme = "EM"
        iban = ""
        bankName = ""
        bic = ""
        paymentTerms = ""
    }

    fun snapshot(): InvoiceSeller = InvoiceSeller(
        name = name,
        longName = longName,
        logoUri = UriReference(logoUri.toString()),
        webAddress = UriReference(webAddress.toString()),
        signatureUri = UriReference(signatureUri.toString()),
        mailFooterHtml = mailFooterHtml,
        mailFooterText = mailFooterText,
        street = street,
        postalCode = postalCode,
        city = city,
        countryCode = countryCode,
        vatId = vatId,
        contactName = contactName,
        contactTitle = contactTitle,
        phone = phone,
        email = email,
        electronicAddress = electronicAddress,
        electronicAddressScheme = electronicAddressScheme,
        iban = iban,
        bankName = bankName,
        bic = bic,
        paymentTerms = paymentTerms,
        paymentDays = paymentDays,
        id = id.toKotlinUuid(), version = version
    )
}
