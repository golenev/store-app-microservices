package org.golenev.commondto

import com.fasterxml.jackson.annotation.JsonIgnoreProperties

/** Список позиций STORE на момент запроса, включая товары с нулевым остатком. */
@JsonIgnoreProperties(ignoreUnknown = true)
internal data class Catalog(val items: List<CatalogItem>)
