/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.maintenance

/** The diagram palette shared by schema cells and measured record cells. */
internal enum class CellPaint(val fill: String) {
    Boolean("#ead5e5"),
    Byte("#efe1cd"),
    UByte("#f5dfbb"),
    Char("#d9e9b5"),
    Short("#c8ded2"),
    UShort("#d8d2ad"),
    Int("#c5ddfa"),
    UInt("#c1e6ef"),
    Float("#f7d1be"),
    Long("#d9cef1"),
    ULong("#c7c5ea"),
    Double("#f0c2c8"),
    UUID("#bfe5da"),
    Opaque("#e1e4e8");

    val cssClass = "cell-${name.lowercase()}"
}
