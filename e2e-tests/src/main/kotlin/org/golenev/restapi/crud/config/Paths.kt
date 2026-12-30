package org.golenev.restapi.crud.config

/** Задаёт путь к списку тарифных правил. Для обращения к одному правилу DAO добавляет его UUID к [path]. */
enum class Paths(val path: String) {
    TARIFF_RULES("/tariffs/rules"),
}
