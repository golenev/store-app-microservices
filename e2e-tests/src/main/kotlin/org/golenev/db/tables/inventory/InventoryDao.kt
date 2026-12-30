package org.golenev.db.tables.inventory

import org.golenev.db.dbStoreExec
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.selectAll

/** Явные запросы Inventory через Exposed; DAO возвращает данные без проверок тестовых инвариантов. */
object InventoryDao {
    /** Читает остаток товара [productId] в магазине [storeId] в отдельной транзакции. При отсутствии позиции возвращает null. */
    fun findByStoreAndProduct(storeId: String, productId: String): InventoryRow? = dbStoreExec {
        InventoryTable.selectAll().where {
            (InventoryTable.storeId eq storeId) and (InventoryTable.productId eq productId)
        }.singleOrNull()?.let { row ->
            InventoryRow(
                stockItemId = row[InventoryTable.stockItemId],
                storeId = row[InventoryTable.storeId],
                productId = row[InventoryTable.productId],
                availableQuantity = row[InventoryTable.availableQuantity]
            )
        }
    }
}
