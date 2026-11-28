/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.meta.persistent

import java.util.UUID
import net.codesup.hardgraph.core.codecs.impl.SingletonObjectBuilderFactory
import net.codesup.hardgraph.core.meta.*
import net.codesup.hardgraph.core.store.registerCollection

internal fun ClassRegistryBuilder.metaConfig() = withBootstrapIds {
    referenceClass<Any>(metadataLayoutId("any"))
    registerCollection(List::class, metadataLayoutId("list"))
    registerCollection(ArrayList::class, metadataLayoutId("array-list"))

    referenceClass<StoredClassLayout>(fixedClassRegistryMetaId) {
        identityManager(IdentifiableIdentityManager())
    }
    valueClass<PayloadEncoding>(metadataLayoutId("PayloadEncoding"))
    valueClass<PayloadEncoding.OrderedProperties>(metadataLayoutId("encoding-properties"))
    valueClass<PayloadEncoding.Content>(metadataLayoutId("encoding-content"))
    valueClass(Content::class, metadataLayoutId("content"))
    valueClass(Content.Slot::class, metadataLayoutId("content-slot"))
    valueClass(Content.Group::class, metadataLayoutId("content-group"))
    valueClass(Content.Repeat::class, metadataLayoutId("content-repeat"))
    valueClass<PayloadEncoding.EnumByName>(metadataLayoutId("encoding-enum"))
    valueClass<PayloadEncoding.DescribedCodec>(metadataLayoutId("encoding-described-codec"))
    valueClass<PayloadEncoding.Codec>(metadataLayoutId("encoding-codec"))
    valueClass<PropertyId>(metadataLayoutId("property-id"))
    valueClass<ProviderId>(metadataLayoutId("provider-id"))
    valueClass<TypeParameter>(metadataLayoutId("type-parameter"))
    valueClass<TypeBound>(metadataLayoutId("type-bound"))
    valueClass<kotlin.reflect.KVariance>(metadataLayoutId("variance"))
    valueClass<kotlin.reflect.KVisibility>(metadataLayoutId("property-visibility"))
    valueClass<TransientDefault>(metadataLayoutId("transient-default"))
    valueClass<ClassKind>(metadataLayoutId("class-kind"))
    valueClass<ClassModality>(metadataLayoutId("class-modality"))
    valueClass<InlineTypeTag>(metadataLayoutId("InlineTypeTag"))
    valueClass<StoredClassLayoutStructure>(metadataLayoutId("StoredClassLayoutStructure"))
    valueClass<StoredPropertyLayout>(metadataLayoutId("StoredPropertyLayout"))
    valueClass<StoredTypeRef>(metadataLayoutId("StoredTypeRef"))
    valueClass<TypeRefTarget>(metadataLayoutId("TypeRefTarget"))
    valueClass<TypeRefTarget.Layout>(fixedId = metadataLayoutId("type-ref-target-layout"))
    valueClass<TypeRefTarget.History>(fixedId = metadataLayoutId("type-ref-target-history"))
    valueClass<TypeRefTarget.Parameter>(fixedId = metadataLayoutId("type-ref-target-parameter"))
    valueClass<TypeRefTarget.Star>(fixedId = metadataLayoutId("type-ref-target-star")) {
        setObjectBuilderFactory(SingletonObjectBuilderFactory(TypeRefTarget.Star))
    }
    valueClass<TypeKind>(metadataLayoutId("TypeKind")) {  }
}

private fun metadataLayoutId(name: String): UUID =
    UUID.nameUUIDFromBytes("hardgraph.registry-metadata.$name.v1".encodeToByteArray())
