package org.golenev.commondto

/** Снимок каталога [storeId] на момент чтения. В [items] входят и распроданные товары. */
internal data class Catalog(val storeId: String, val items: List<CatalogItem>)
