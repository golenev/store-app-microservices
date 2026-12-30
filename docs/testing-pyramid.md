# Пирамида тестирования магазина

[Как выбрать проверки](test-design.md) · [Таблицы по функциям](test-scenarios.md) · [Бизнес-правила](business-rules.md) · [CASES-01–34](../CASES.md#сценарии) · [Запуск](#запуск)

Это указатель по исходникам. Номера В1, Т1, Н2 и другие ведут к строкам таблиц. Номера CASES относятся к поведению магазина, Allure ID к пяти сквозным тестам. Один метод с несколькими наборами данных даёт несколько запусков. Состав тестов и результаты прогона учитываем отдельно.

**Попробуйте на примере корзины.** Найдите [Р2](test-scenarios.md#изменение-корзины). При пяти единицах в наличии открываем `CartComponentTest.refusesExcessWithoutChangingVersion`. Если STORE сначала попробует записать шесть, а потом откажет, увидим лишнюю команду. Теперь откройте `StoreApiDatabaseTest.independentCartsCanEachHoldTheFullStock`. Здесь видно, что в двух корзинах может лежать по пять, в магазине по-прежнему пять, а отказ не увеличил версию. В [Б4](test-scenarios.md#покупка-в-браузере) покупатель выкупает все пять единиц. Наконец можно проверить, что страница не даёт добавить товар при нулевом остатке.

## Unit / Pure Functions

В сервисах используем тег `unit`. Передаём значения прямо функции, проверяем точный результат или отказ. У нескольких функций нет публичного метода, поэтому тест вызывает их через `ReflectionUtils`. При переименовании такого метода потребуется изменить и тест.

- [StorePureLogicTest](../store-service/src/test/java/com/shop/store/pyramid/logic/StorePureLogicTest.java) проверяет цену `100.05`, ноль и лишнюю цифру после запятой.
- [WarehousePureLogicTest](../warehouse-service/src/test/java/com/shop/warehouse/pyramid/logic/WarehousePureLogicTest.java) проверяет пробел в идентификаторе и длины 64 и 65 символов.
- [TariffPureLogicTest](../tariffs-service/src/test/java/com/tariffs/pyramid/logic/TariffPureLogicTest.java) проверяет запись нулевой ставки, удаление лишних нулей и сохранение шести значимых знаков (Н1).
- [common.test.js](../ui-tests/common.test.js) вызывает функции формы поставщика без браузера (В1, В2).

**Что доказывают контракты.** В отдельном модуле [EventContractTest](../contract-tests/src/test/java/com/shop/contracts/EventContractTest.java) и [HttpContractTest](../contract-tests/src/test/java/com/shop/contracts/HttpContractTest.java) проверяют [примеры и описания v1](../contract-tests/contracts/README.md) локально. Объект проверки на уровне Unit здесь сам контракт. Если убрать `deliverySequence` из примера, схема должна его отклонить. Чтобы убедиться, что STORE применит приходы в правильном порядке, нужен К2. В состав запуска по тегам сервисов модуль контрактов не входит.

## Component

Тег `component`. Обработчики и разбор входа настоящие. Для сетевых вызовов и хранилищ подставляем ответы. Docker не нужен.

- [DeliveryProductTest](../warehouse-service/src/test/java/com/shop/warehouse/pyramid/logic/DeliveryProductTest.java) проверяет UUID, тип и количество до отправки, отличает ошибку строки от неверной версии сообщения и ключа (В1, В3, В4, П2, П3).
- [DeliveryPricingComponentTest](../warehouse-service/src/test/java/com/shop/warehouse/pyramid/module/DeliveryPricingComponentTest.java) при отказе на втором товаре проверяет, что WAREHOUSE назначает повтор и не пытается провести часть поставки (Ц3).
- [TariffComponentTest](../tariffs-service/src/test/java/com/tariffs/pyramid/module/TariffComponentTest.java) вызывает контроллер через MockMvc. Проверяет выбор ошибки при 0 и 2 совпадениях, ставку при 1, отказ хранилища, проверку диапазона и команды репозиторию при 999 и 1000 правилах (В4, Т1–Т5, Н2, Н6).
- [ShopCodecTest](../store-service/src/test/java/com/shop/store/pyramid/logic/ShopCodecTest.java) проверяет разбор JSON, типы и ограничения вложенных полей, время, суммы, дубли и контрольную сумму поставки (В4, К1–К3, Р1). Готовая модель скрыла бы разницу между числом и строкой в запросе.
- [CartComponentTest](../store-service/src/test/java/com/shop/store/pyramid/module/CartComponentTest.java) проверяет команды на изменение количества при остатке пять и отказ при закрытой корзине (Р2, О5).

## Component-Integration

Тег `component-integration`. Выбор зависимости определяется тем, где можно увидеть ошибку.

### HTTP без БД

[DeliveryPricingHttpTest](../warehouse-service/src/test/java/com/shop/warehouse/pyramid/http/DeliveryPricingHttpTest.java) запускает локальный сервер на свободном порту. Настоящий `TariffClient` WAREHOUSE отправляет запрос для каждой строки, читает ставку и версию, округляет цену и обрабатывает ошибки (Ц1, Ц2, Ц5). Сервер задаёт ответы. В этом тесте не выполняется SQL выбора наценки, цены проверяются перед передачей на сохранение.

### PostgreSQL в Testcontainers

Сервисы используют отдельные базы `postgres:16-alpine` с миграциями Flyway. MockMvc выполняет маршрутизацию и преобразование JSON без сетевого порта. При проверке записи после окончания транзакции читаем состояние заново. Для конкуренции тесты удерживают строку и наблюдают ожидание блокировки. Вызов обработчика с входным JSON не подтверждает доставку через Kafka.

- [TariffApiDatabaseTest](../tariffs-service/src/test/java/com/tariffs/pyramid/api_database/TariffApiDatabaseTest.java) проверяет 15 начальных диапазонов каждого города, пересечение диапазонов и чтение после PUT и DELETE. Отдельный код города изолирует изменения от исходных ставок (Т1–Т5, Н2–Н5).
- [WarehouseApiDatabaseTest](../warehouse-service/src/test/java/com/shop/warehouse/pyramid/api_database/WarehouseApiDatabaseTest.java) проверяет API чтения и повтора расчёта, защиту справочника и владельца расчёта (П4, Ц4).
- [DeliveryPersistenceTest](../warehouse-service/src/test/java/com/shop/warehouse/pyramid/api_database/DeliveryPersistenceTest.java) проверяет приёмку, конфликты, отказ с сохранением исходных полей, повторный расчёт и очередь отправки (П1–П3, Ц3, Ц4, С1). Расчёт запускает сам тест. Оба класса WAREHOUSE используют контейнер контекста Spring и удаляют данные только своих поставок.
- [StoreApiDatabaseTest](../store-service/src/test/java/com/shop/store/pyramid/api_database/StoreApiDatabaseTest.java) проверяет [записи JPA и границы транзакций](store-jpa.md), каталог, две корзины, конкуренцию за товар, повторы ключей, откат и очередь отправки (К1–К5, Р1–Р4, О1–О5, Д1, Д2, Д4, С1, С2). Для О4 только в контейнере теста вводим запрет на вставку в `store_outbox` и снимаем его после попытки оформления.

STORE очищает данные сценариев в контейнере между тестами. В обоих сервисах магазины S-1 и S-2 созданы миграциями и сохраняются. Рабочие базы Docker Compose этим тестам не нужны.

### Что стало с девятью операциями TARIFFS

- `TAR-CRUD-001–004`. Создание, чтение, замена и удаление проверяются через API с независимым чтением БД. Проверки лимита и порядка блокировок остались у компонента.
- `005–007`. Для трёх маршрутов компонент проверяет ответ 404. При реальном GET отсутствие строки видно после удаления. Для PUT и DELETE дополнительно проверяем сохранность соседнего правила в БД.
- `008–009`. Для равных границ при POST и PUT проверяем 400 до первого вызова репозитория. При замене существующего правила дополнительно сверяем прежние колонки и версию через SQL и GET.
- `010–012`. Сохранили прямое изменение, удаление через SQL и чтение списка.

Отдельный прогон операций с базой через те же сервисы дублировал проверку через API. Клиент управления правилами для WireMock существовал только в тестах. У приложения есть HTTP-клиент для запроса наценки, его проверяем в WAREHOUSE.

## E2E

Один стенд с браузером, тремя сервисами, их базами и Kafka. [Пять путей Б1–Б5](test-scenarios.md#покупка-в-браузере) показывают совместную работу магазина. [Пробелы и ограничения](test-scenarios.md#где-заканчиваются-доказательства) включают перезапуски, сбои отправки и независимость двух браузерных сессий.

## Структура автотестов на Kotlin

Все пять сценариев начинают с поставки в Москву через браузер. Ожидаемые цены заданы по [начальным ставкам](business-rules.md#категории-и-наценки) для `NON_FOOD`. Тесты ждут появления товара в STORE по его UUID, поскольку `POSTED` означает завершение расчёта в WAREHOUSE и не гарантирует доставку прихода.

| Allure ID | Сценарий | Что подтверждает результат |
| --- | --- | --- |
| 161 | Полный цикл покупки | 10 единиц по 100 ₽ поступают на витрину по 120 ₽. В корзине 3 единицы на 360 ₽, в наличии по-прежнему 10. После оформления остаётся 7 в каталоге и в БД, в Kafka приходит заявка на 360 ₽. |
| 162 | Два товара с разными наценками | Закупочные цены 100 и 500 ₽ дают 120 и 625 ₽. Покупатель берёт 2 и 1 единицу на 865 ₽. Из 10 и 4 остаются 8 и 3. В сообщении проверяются обе позиции. |
| 150 | Пополнение и переоценка | Две поставки по 5 единиц с одним UUID дают 10 по новой цене 240 ₽. После покупки двух единиц и ещё одной поставки в наличии 9 по 360 ₽. Сумма оформленной заявки остаётся 480 ₽. |
| 165 | Выкуп всего остатка | Покупка всех 5 единиц за 600 ₽ обнуляет остаток. В новой открытой корзине у товара недоступны выбор количества и кнопка добавления. |
| 151 | Повтор оформления | После отправки заявки на одну единицу из пяти прокси подменяет тело ответа. При перезагрузке браузер повторяет исходное тело и ключ. Номер заявки совпадает с первым расходом, списание одно, осталось 4 единицы. |

- [UiOrderKafkaE2ETest](../e2e-tests/src/test/kotlin/org/golenev/tests/e2e_tests/UiOrderKafkaE2ETest.kt) проверяет 161 и 162. Читатель Kafka стартует до первой поставки и находит `OrderSubmitted` по `submissionId`.
- [HtmlE2ETest](../e2e-tests/src/test/kotlin/org/golenev/tests/e2e_tests/HtmlE2ETest.kt) проверяет 150, 165 и 151. Функция `prepareCartTemplate` создаёт новый товар, поставляет пять единиц и добавляет заданное количество в корзину.
- [DriverConfig](../e2e-tests/src/main/kotlin/org/golenev/ui/config/DriverConfig.kt) настраивает Selenide и прокси. Действия на страницах находятся в `ui/pages`, обработчик Allure и расширения `name` в `ui/allure`.
- [DbFactory](../e2e-tests/src/main/kotlin/org/golenev/db/DbFactory.kt) подключается к STORE. `InventoryDao` ищет остаток по магазину и UUID товара, `StockExpensesDao` читает списания по идентификатору позиции. В БД тесты только читают данные. Для каждой поставки приложение формирует новый `deliveryId`. Поставки, корзины и заявки сохраняются после прогона.

## Запуск

Команды выполняются из корня проекта после [согласования прогона](../AGENTS.md#тесты). Для сервисов нужны JDK 21 и Maven. При первом запуске после смены набора используйте `clean`, чтобы не запустить старые скомпилированные классы.

Для отдельных функций, локальной проверки контрактов и компонентов без Docker можно выбрать нужную команду.

```shell
mvn -pl store-service,tariffs-service,warehouse-service "-Dgroups=unit" clean test
npm --prefix ui-tests run test:unit
mvn -pl contract-tests clean test
mvn -pl store-service,tariffs-service,warehouse-service "-Dgroups=component" clean test
```

Для проверки только HTTP-клиента WAREHOUSE не требуется Docker.

```shell
mvn -pl warehouse-service "-Dtest=DeliveryPricingHttpTest" clean test
```

Для уровня Component-Integration или полного набора Java нужен работающий Docker. Выберите одну команду.

```shell
mvn -pl store-service,tariffs-service,warehouse-service "-Dgroups=component-integration" clean test
mvn clean verify
```

Для [согласованного запуска](../AGENTS.md#тесты) пяти E2E нужны JDK 21, Chrome и отдельный стенд с исходными тарифами. Из корня проекта в PowerShell выполните

```powershell
docker compose up -d --build --wait
.\e2e-tests\gradlew.bat -p e2e-tests test
```

В Linux после запуска стенда выполните `bash e2e-tests/gradlew -p e2e-tests test`. По умолчанию тесты используют STORE на `http://localhost:6789`, PostgreSQL на `localhost:34567` и Kafka на `localhost:9092`. Для настройки одного стенда используются `E2E_STORE_URL`, `E2E_POSTGRES_PORT` и `E2E_KAFKA`.
