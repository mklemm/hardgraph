/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package com.kscs.timebill.persistence

import jakarta.persistence.AttributeConverter
import java.net.URI

/** XML-registered converter: URI references stay readable VARCHAR values in the database. */
class UriAttributeConverter : AttributeConverter<URI, String> {
    override fun convertToDatabaseColumn(attribute: URI?): String? = attribute?.toString()
    override fun convertToEntityAttribute(dbData: String?): URI? = dbData?.let(::URI)
}
