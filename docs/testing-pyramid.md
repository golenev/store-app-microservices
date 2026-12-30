# Учебный набор уровней тестирования

[Бизнес-правила магазина](business-rules.md) · [Сценарии CASES-01–34](../CASES.md#сценарии) · [Запуск](../README.md#проверки)

## Состав проверок для V5

| Набор | Количество запусков | Что проверяет |
| --- | --- | --- |
| Java | 263 | 69 контрактных проверок, 102 в STORE, 63 в TARIFFS, 29 в WAREHOUSE |
| JavaScript | 4 | Проверка UUID и нормализация денежных значений в форме |
| Kotlin API | 21 | 9 проверок тарифных правил через HTTP и 12 с доступом к БД |
| Kotlin с браузером | 15 | 13 сценариев `HtmlE2ETest` и 2 сценария `UiOrderKafkaE2ETest` с чтением сообщения заявки |

Количество соответствует [проверенному набору V5](https://github.com/golenev/store-app-microservices/actions/runs/52604596017). Ниже отдельно сохранены результаты предыдущих этапов. Номера CASES обозначают бизнес-сценарии, один сценарий может проверяться несколькими тестами на разных уровнях.

## Типы товаров и UUID

- В `DeliveryProductTest`, `ShopCodecTest` и `TariffCrudMockitoTest` модульные проверки перебирают значения перечисления `ProductType`. Проверки контракта сопоставляют категории со схемой JSON. Неверные коды продукта, старый FOOD и повтор одного UUID в разных регистрах проверяются отдельно.
- `TariffApiDatabaseTest.quotesCityRates` проверяет 15 ценовых диапазонов для каждого из двух городов на реальной PostgreSQL после применения миграций.
- Один сквозной сценарий `HtmlE2ETest.productTypesAndGeneratedIds` проверяет отказ до отправки неверного UUID, создаёт через форму четыре поставки и сверяет типы, цены и остатки в каталоге.

## Расчёт наценки на каждую строку

`DeliveryPricingHttpTest.requestsQuoteForEachLine` запускает обработку двух строк с одинаковыми условиями. Настоящий HTTP-клиент WAREHOUSE обращается к локальному серверу, который меняет ставку между запросами. Тест проверяет число запросов, цены и версии правил до передачи на сохранение. База WAREHOUSE в этой проверке не участвует.

`TariffApiDatabaseTest.quotesCurrentRuleOnEveryRequest` выполняет одинаковые GET через MockMvc до и после прямых изменений в PostgreSQL. Проверяет заголовок `Cache-Control: no-store`, версию, ставку и ошибку после удаления правила.

## Справочник магазинов

Магазины создаёт только Flyway. STORE проверяет выбор двух магазинов независимо от наполнения каталога и запрет удаления пустого магазина. WAREHOUSE проверяет неизменность привязки к городу при работающем счётчике поставок. В браузере `HtmlE2ETest.sharesStoreSelectionWithSupplier` проверяет список на обеих страницах и сохранение выбора в одной вкладке.

В STORE 12 сценариев проверяют JPA напрямую. В WAREHOUSE одна проверка обращается к справочнику через SQL. Автотесты не создают собственные магазины. При изменении тарифов тестовый город изолирует правила в TARIFFS и не добавляет запись в справочники STORE или WAREHOUSE.

## Перевод STORE на JPA

14 API-сценариев STORE сохранены и переведены на JPA-подготовку/чтение PostgreSQL. Рядом добавлены 11 `STORE-JPA-001`–`011`: прямые транзакционные проверки приходов, цен, атомарности после flush, конкуренции, UNIQUE и outbox. Они находятся в `StoreApiDatabaseTest` с тегом `api-database`, но новые методы проверяют сервисы/репозитории напрямую и не объявляются HTTP-проверками. SQL-схему создаёт production Flyway, Hibernate использует validate; H2 и Kafka не применяются.

На момент перехода на JPA набор STORE включал 61 проверку логики, 14 сценариев API/JPA и 11 прямых проверок JPA/PostgreSQL, всего **86 запусков**. Общий набор на Java включал **202 запуска**. До последнего дополнения прошёл полный `verify` (**201/201**), затем отдельно STORE `verify` (**86/86**), без ошибок и пропусков. Остальные модули после полного прогона не менялись. На этом этапе Kotlin E2E локально не запускались.

Проверяемые методы перечислены в CASES; учебное объяснение, команды и ограничения — [store-jpa.md](store-jpa.md).

## Входной контракт STORE

`com.shop.store.pyramid.logic.ShopCodecTest` содержит **72 запуска** с тегом `logic`. DTO читаются напрямую через Jackson; Bean Validation проверяет поля и связанные условия. Spring, HTTP, БД и Kafka в этом классе не запускаются. Проверяются строгие JSON-типы, пропущенные/null/лишние/повторные поля, границы quantity/version, UUID/UTC, уникальность строк/продуктов, денежные значения и расчёт цены, размер поставки, Unicode, изоляция общего mapper и чтение снимка корзины. Контрольная сумма зафиксирована для поставки с UUID товара. Перестановка строк и масштаб наценки не меняют сумму, изменение содержимого меняет.

Ещё три теста `StorePureLogicTest` проверяют цену в `ShopInputValidator`. Вместе с `ShopCodecTest` это 75 проверок логики. В STORE также есть 15 проверок API с PostgreSQL и 12 прямых проверок JPA.

Новый набор позволяет сравнить одинаковые CRUD-сценарии тарифных правил на четырёх границах проверки: Mockito, учебный HTTP-клиент с WireMock, PostgreSQL и публичный API. Чистые функции проверяются отдельно. Реестр ниже связывает бизнес-сценарий с ID каждой реализации; это ID нового набора, а не номера исторических CASES.

Часть прежних сквозных проверок отказов удалена при пересмотре набора. Проверки гонок за остаток, повторов ключа и отката в STORE работают с PostgreSQL. Для них не требуются браузер и Kafka. [Что проверяют отдельные наборы](../CASES.md#актуальное-покрытие).

## Как различаются уровни

| Уровень | Что работает своим кодом | Что подменено | Какие ошибки можно обнаружить |
| --- | --- | --- | --- |
| Чистая логика, `logic` | Форматирование ставки, проверка цены и идентификатора | Внешних вызовов нет | Неверный формат, изменение точности, неправильная граница |
| Модуль, `module` | TariffRuleService и Bean Validation | TariffRuleRepository через Mockito | Неправильная реакция сервиса, параметры сохранения, лишние вызовы |
| HTTP, `http` | Учебный TariffRulesHttpClient, RestClient, Jackson и HTTP-сервер WireMock | Сервер задаёт ответы вместо TARIFFS | Неверный метод/путь/тело запроса, чтение ответа, преобразование статуса и кода ошибки |
| PostgreSQL, `database` | TariffRuleService, транзакционный прокси Spring, репозиторий, миграции и движок PostgreSQL | Внешние сервисы не участвуют | SQL, сохранение полей и версий, отсутствие записи после отказа |
| Развёрнутая система, `api` | Приложение TARIFFS и его инфраструктура | Ничего | Ошибки маршрутов, HTTP-статусов, сериализации, конфигурации и сохранения через API |

Контейнер не является отдельным уровнем. Testcontainers создаёт отдельную PostgreSQL со своей схемой и данными. Это проверка интеграции компонентов с БД, даже если приложение целиком не запускается. Успешный ответ Mockito не доказывает, что SQL выполнится; PostgreSQL-проверка это проверяет. Верхний API-набор знает только публичные маршруты: после записи выполняет GET вместо SQL.

`ReflectionUtils` находит и вызывает существующие функции. Он не создаёт Spring beans, не подменяет зависимости и не активирует `@Transactional`. Выбраны функции, работающие только с входными значениями. У formatRate и price открывается private-доступ; identifier публичный и мог бы вызываться напрямую. Имена методов проверяются при запуске, поэтому переименование private-функции требует обновления теста.

Одинаковое число сценариев на нескольких уровнях выбрано для обучения. В обычной пирамиде быстрых изолированных проверок больше, чем дорогих проверок развёрнутой системы. Простой CRUD API-тест проверяет развёрнутую систему, но сам по себе не проходит весь пользовательский путь поставки и оформления заявки. Этот путь остаётся в защищённом E2E-пакете.

## Общие данные и девять сценариев CRUD

Исходное правило: NON_FOOD, RUB, lowerBound=0.00, upperBound=500.00, markupRate=0.20. Полная замена: DRY_FOOD, RUB, lowerBound=5.00, upperBound=null, markupRate=0.30. Ошибочный ввод: границы 100.00 и 100.00. null верхнего предела означает отсутствие верхней границы, а не отсутствие поля запроса.

UUID создаётся независимо для каждого сценария; неизвестный UUID обозначает отсутствующую запись. В изолированных тестах город PYRAMID, во внешнем API — уникальный PYR-UUID. Это изоляция инфраструктуры: значение cityId не меняет проверяемые правила. Подготовка записи на Mockito-уровне задаёт ответ зависимости; на других уровнях выполняется реальное создание. Действия и ожидаемые бизнес-поля совпадают. Дополнительные проверки вызовов Mockito и HTTP Location относятся к соответствующей границе.

| ID сценария | Исходное состояние, действие и результат | Метод на уровнях Mockito, WireMock и PostgreSQL |
| --- | --- | --- |
| TAR-CRUD-001 | Создать исходное правило. UUID задан сервером, version=1, все поля сохранены | createsRule |
| TAR-CRUD-002 | Правило версии 1 существует. Прочитать по UUID: все поля совпадают | readsRule |
| TAR-CRUD-003 | Заменить правило целиком: UUID прежний, version=2, все новые поля и null сохранены | replacesRule |
| TAR-CRUD-004 | Удалить существующее правило. Чтение возвращает NOT_FOUND/404 | deletesRule |
| TAR-CRUD-005 | Прочитать отсутствующий UUID: NOT_FOUND/404 | rejectsMissingRead |
| TAR-CRUD-006 | Заменить отсутствующий UUID: NOT_FOUND/404, запись не создаётся | rejectsMissingUpdate |
| TAR-CRUD-007 | Удалить отсутствующий UUID: NOT_FOUND/404 | rejectsMissingDelete |
| TAR-CRUD-008 | Создать правило с равными границами: VALIDATION_ERROR/400, новых правил нет | rejectsInvalidCreate |
| TAR-CRUD-009 | Заменить существующее правило вводом с равными границами: VALIDATION_ERROR/400, исходные поля и version сохранены | rejectsInvalidUpdate |

Для каждой строки существуют ID с суффиксами `-MOCK`, `-HTTP`, `-DB`, `-API`. Например, TAR-CRUD-003-MOCK, TAR-CRUD-003-HTTP, TAR-CRUD-003-DB и TAR-CRUD-003-API — четыре реализации одного сценария полной замены. ID присутствуют в документации и DisplayName Java-тестов. API-сценарии сохраняют ID в AllureId; их DisplayName описывает поведение тарифного правила без технического префикса.

| Суффикс ID | Исходный файл | Подготовка и проверка состояния |
| --- | --- | --- |
| MOCK | [TariffCrudMockitoTest](../tariffs-service/src/test/java/com/tariffs/pyramid/module/TariffCrudMockitoTest.java) | Явные ответы Mockito; реальная валидация; проверка вызовов репозитория |
| HTTP | [TariffCrudWireMockTest](../tariffs-service/src/test/java/com/tariffs/pyramid/http/TariffCrudWireMockTest.java) | Реальные запросы учебного клиента; ответы и состояние списка заданы WireMock; точная проверка метода, пути и тела |
| DB | [TariffCrudPostgresTest](../tariffs-service/src/test/java/com/tariffs/pyramid/database/TariffCrudPostgresTest.java) | Production Flyway и сервис; отдельный контейнер; чтение после завершения транзакции |
| API | [TariffCrudApiTest](../e2e-tests/src/test/kotlin/org/golenev/tests/backend/blackbox/TariffCrudApiTest.kt) | POST/GET/PUT/DELETE публичного API; собственный город; адресное удаление собственных правил |

В PostgreSQL-наборе Spring создаёт только datasource, JdbcTemplate, репозиторий, Validator и транзакционный сервис. Тест не оборачивается общей откатываемой транзакцией: последующий get проверяет результат уже завершённого вызова. Девять сценариев подтверждают перечисленные результаты; они не доказывают конкурентную безопасность или восстановление после рестарта.

## Структура автотестов на Kotlin

В модуле `e2e-tests` [сценарии](../e2e-tests/src/test/kotlin/org/golenev/tests) описывают исходные условия, действия и проверки. Общие этапы оформлены функциями с суффиксом `Template`. Например, в `TariffCrudApiTest` функция `prepareRuleTemplate` только собирает `RuleInput`, а `createRuleTemplate` отправляет POST и сохраняет UUID для удаления правила после теста.

| Часть теста | Как устроена |
| --- | --- |
| Запросы к API | [TariffCrudServiceDao](../e2e-tests/src/main/kotlin/org/golenev/restapi/crud/endpoints/TariffCrudServiceDao.kt) задаёт путь и параметры операции. `BaseSpecification` настраивает Rest Assured, `RequestExecutor` отправляет запрос, `ResponseValidator` проверяет HTTP-статус. |
| Проверки ответа | Сценарий разбирает ответ в `TariffRule` или `ApiError` и проверяет поля через Kotest в шагах Allure. Для списка правил DAO возвращает `TariffRulesResponse`. |
| Работа с PostgreSQL | [DbFactory](../e2e-tests/src/main/kotlin/org/golenev/db/DbFactory.kt) выбирает подключение для транзакции Exposed. Например, `TariffRulesTable` описывает таблицу, а `TariffRulesDao` читает и изменяет строки через `dbTariffsExec`. |
| Браузер | [DriverConfig](../e2e-tests/src/main/kotlin/org/golenev/ui/config/DriverConfig.kt) настраивает Selenide. Классы в `ui/pages` описывают действия на страницах. Обработчик событий и расширения `name` в `ui/allure` помогают показывать в отчёте действия с понятными именами элементов. |
| Сообщения Kafka | [UiOrderKafkaE2ETest](../e2e-tests/src/test/kotlin/org/golenev/tests/e2e_tests/UiOrderKafkaE2ETest.kt) запускает чтение до первой поставки. После оформления тест находит событие `OrderSubmitted` по `submissionId` и сверяет его с данными заявки. |

`TariffCrudApiTest` готовит данные, проверяет состояние и удаляет свои правила только через HTTP. [TariffCrudDatabaseApiTest](../e2e-tests/src/test/kotlin/org/golenev/tests/backend/whitebox/TariffCrudDatabaseApiTest.kt) дополнительно сверяет результат запроса с записями в PostgreSQL.

## Граница WireMock

В production WAREHOUSE есть TariffClient для GET /tariffs/quote, но нет HTTP-клиента CRUD. Для сохранения одинаковых девяти CRUD-сценариев добавлен отдельный учебный [TariffRulesHttpClient](../tariffs-service/src/test/java/com/tariffs/pyramid/http/TariffRulesHttpClient.java) только в src/test. Он выполняет запросы своим кодом; WireMock возвращает явно заданные ответы. Production-код ради примера не меняется.

Этот HTTP-набор проверяет интеграцию учебного клиента с HTTP, а не TariffRuleService. Равенство списка после отказа и version=2 при замене в этом наборе заданы ответами сервера. Они показывают правильное чтение результата, но не доказывают сохранение или откат. За эти свойства отвечают DB/API-наборы. Запросы проверяются по методу, пути и полному JSON, включая upperBound=null. Наличие зависимости spring-cloud-contract-wiremock не означает выполнение контрактных тестов или изменение защищённого contract-tests.

WireMock и PostgreSQL — направления интеграционного тестирования: первое проверяет HTTP-границу, второе SQL-границу. PostgreSQL не является обязательным «следующим уровнем» после WireMock. В обоих случаях приложение целиком поднимать необязательно.

## Независимые проверки чистой логики

| ID | Вход и ожидаемый результат | Файл и метод |
| --- | --- | --- |
| STORE-LOGIC-001 | Цена 100.05 сохраняется без изменения | [StorePureLogicTest](../store-service/src/test/java/com/shop/store/pyramid/logic/StorePureLogicTest.java), preservesExactPrice |
| STORE-LOGIC-002 | Цена 0.00 отклоняется как VALIDATION_ERROR | StorePureLogicTest, rejectsZeroPrice |
| STORE-LOGIC-003 | Цена 100.005 отклоняется, а не округляется | StorePureLogicTest, rejectsExcessPrecision |
| WH-LOGIC-001 | Идентификатор D-1 сохраняется | [WarehousePureLogicTest](../warehouse-service/src/test/java/com/shop/warehouse/pyramid/logic/WarehousePureLogicTest.java), acceptsIdentifier |
| WH-LOGIC-002 | D 1 отклоняется из-за пробела | WarehousePureLogicTest, rejectsWhitespace |
| WH-LOGIC-003 | 64 символа принимаются, 65 отклоняются | WarehousePureLogicTest, checksLengthBoundary |
| TAR-LOGIC-001 | Ставка 0.200000 превращается в 0.20 | [TariffPureLogicTest](../tariffs-service/src/test/java/com/tariffs/pyramid/logic/TariffPureLogicTest.java), removesTrailingZeros |
| TAR-LOGIC-002 | Ставка 0.123456 сохраняет все цифры | TariffPureLogicTest, preservesFractionalPrecision |
| TAR-LOGIC-003 | Нулевая ставка форматируется как 0.00 | TariffPureLogicTest, formatsZero |

Эти девять методов не связаны с CRUD-ID. Они показывают расчёты и валидацию отдельных значений; выполнение ручек, SQL и взаимодействие компонентов не проверяются.

## Запуск

JDK 21 обязателен. Из корня репозитория:

```shell
# Контрактный модуль
mvn -pl contract-tests test
# Чистая логика и Mockito без Docker
mvn -pl store-service,tariffs-service,warehouse-service "-Dgroups=logic,module" test
# Девять HTTP-сценариев с WireMock без Docker
mvn -pl tariffs-service -Dgroups=http test
# Девять PostgreSQL-сценариев; Docker обязателен
mvn -pl tariffs-service -Dgroups=database test
# Контракты и весь сервисный набор
mvn test
```

Развёрнутая система и отдельный API-набор, PowerShell:

```powershell
docker compose up -d --build --wait
.\e2e-tests\gradlew.bat -p e2e-tests test --tests org.golenev.tests.backend.blackbox.TariffCrudApiTest
```

На Linux: `bash e2e-tests/gradlew -p e2e-tests test --tests org.golenev.tests.backend.blackbox.TariffCrudApiTest`.
`PYRAMID_TARIFFS_URL` меняет адрес нового API-набора, по умолчанию http://localhost:6790. У защищённого E2E остаются прежние переменные E2E_*.

Контракты не добавляются в сопоставление CRUD. Проверки Kafka на нижних уровнях не создаются. Полный запуск Gradle включает 9 blackbox, 12 whitebox и сохранённые 13 тестов защищённого пакета; запуск только API-класса не является результатом этих 13 E2E.

## Исторические результаты проверок

7 октября 2026 на JDK 21:

- Чистый Maven clean verify: **98/98**, без ошибок и пропусков — 62 неизменённых контрактных, 9 чистой логики, 9 Mockito, 9 WireMock, 9 PostgreSQL.
- Отдельный `TariffCrudApiTest`: **9/9**, без ошибок и пропусков. Приложения запущены в отдельном Compose-проекте shop-pyramid на портах 17689/17690/17691; PostgreSQL 15477, Kafka 19097, Redis 16397. Production JAR собраны Maven из текущей ветки и подключены к локальным runtime-образам. Шесть сервисов прошли штатные healthcheck.
- Весь Kotlin-набор, включая сохранённые классы и обвязку, компилируется. Сохранённые 13 E2E в этой задаче не запускались; их успех не выводится из CRUD-прогона.
- Git diff для contract-tests, production-исходников, защищённого E2E-пакета, прежних src/main/src/test/utils, Gradle-настроек и Compose пустой.

Команды фактического локального прогона: `mvn -o -B -ntp -s target/pyramid-maven-settings.xml clean verify` и `gradlew.bat -p e2e-tests --offline test --tests org.golenev.tests.backend.blackbox.TariffCrudApiTest` с PYRAMID_TARIFFS_URL=http://localhost:17690. Локальный Maven settings пустой и использует заполненный кеш зависимостей; он не входит в Git. Обычные воспроизводимые команды приведены выше. Удалённый CI проверяется отдельно.

### Проверка после переработки API-набора, 8 октября 2026

Для API-тестов в `org.golenev.restapi.crud` настроили адрес TARIFFS, проверку ожидаемого HTTP-статуса и PUT для полной замены правила. Для тел запросов и ответов ввели модели Kotlin. Удалили `PyramidResponse`, разбор данных через `Map` и `JsonNode`, выбор HTTP-метода по строке и вспомогательные обёртки проверок. Сохранили все девять сценариев с их идентификаторами и прежние классы для E2E.

Команда `.\e2e-tests\gradlew.bat -p e2e-tests --offline test --tests org.golenev.tests.backend.blackbox.TariffCrudApiTest` на JDK 21 — **9/9**, без ошибок и пропусков. Использовано работающее приложение `shop-runtime`, TARIFFS http://localhost:6790. Тесты удалили только собственные правила. Весь Kotlin-модуль скомпилирован; контрактные, Java-тесты и защищённые E2E повторно не запускались.


### Маршруты тарифного правила в Allure

В новом API-наборе субъект — тарифное правило для товаров конкретного города. Названия сценариев и бизнес-шаги описывают его исходные условия, изменение либо отказ и наблюдаемый итог. Идентификатор сохранённого правила связывает шаги одной истории. Технические HTTP-операции показаны вложенными шагами DAO; тела запросов и ответов сохранены во вложениях. ID и девять бизнес-сценариев не изменены. Имена API-методов приведены отдельно после перехода на стиль `should...`:

| ID | Метод API-теста |
| --- | --- |
| TAR-CRUD-001-API | shouldCreateTariffRuleWithVersionOne |
| TAR-CRUD-002-API | shouldReadTariffRuleWithOriginalTerms |
| TAR-CRUD-003-API | shouldReplaceTariffRuleTermsWithVersionTwo |
| TAR-CRUD-004-API | shouldDeleteCreatedTariffRule |
| TAR-CRUD-005-API | shouldRejectReadingMissingTariffRule |
| TAR-CRUD-006-API | shouldRejectReplacingMissingTariffRuleWithoutCreatingIt |
| TAR-CRUD-007-API | shouldRejectDeletingMissingTariffRule |
| TAR-CRUD-008-API | shouldRejectCreatingTariffRuleWithEmptyPriceRange |
| TAR-CRUD-009-API | shouldPreserveTariffRuleAfterRejectedReplacement |

После изменения нейминга: отдельный API-прогон **9/9**. Проверены фактические JSON в `e2e-tests/build/allure-results`: девять успешных результатов с уникальными прежними ID, бизнес-маршруты одного субъекта, вложенные HTTP-шаги DAO и существующие файлы вложений запросов/ответов.

Подготовка данных нового API-набора вынесена в отдельные шаги Allure: выбор изолированного города, исходные условия наценки, допустимая замена и намеренно равные границы 100.00 рублей. Название шага объясняет конкретные условия и причину недопустимости; подготовка отделена от отправки и изменения сохранённого правила.

После добавления подготовки данных отдельный API-прогон — **9/9**. В фактических Allure JSON проверены шаги подготовки каждого сценария, выбор города в предусловии и порядок: недопустимые условия подготовлены до попытки создания или замены.

По отдельному запросу на очистку тестового дерева удалены 13 неиспользуемых функций `Shop` и неиспользуемое свойство `Scope.city`, оставшиеся после удаления серверных тестов. Используемые `publish`, `catalog`, `stock`, `put` и `Scope.store` сохранены без изменения реализации; классы защищённого E2E-пакета не изменены. Пустые каталоги прежних пакетов `pyramid` удалены из локального checkout; Git пустые каталоги не хранит.

Проверка очистки: `gradlew.bat -p e2e-tests --offline testClasses` на JDK 21 — успешно; весь Kotlin-модуль компилируется. Тела четырёх сохранённых методов `Shop` сравнены с предыдущим коммитом и совпадают. Повторный запуск сценариев не выполнялся: удалены только недостижимые функции и пустые каталоги.

## Blackbox и whitebox API тарифных правил

Существующие девять HTTP-сценариев перенесены без изменения поведения в `org.golenev.tests.backend.blackbox.TariffCrudApiTest`. Их ID `TAR-CRUD-001-API`–`TAR-CRUD-009-API` сохранены; чтения БД в этом классе нет.

Новый класс [TariffCrudDatabaseApiTest](../e2e-tests/src/test/kotlin/org/golenev/tests/backend/whitebox/TariffCrudDatabaseApiTest.kt) расположен рядом в `backend.whitebox`. Он обращается к развёрнутой TARIFFS через тот же сервисный DAO и непосредственно к её PostgreSQL через Exposed: `DbFactory`, `dbTariffsExec`, отдельные `TariffRulesTable`, `TariffRuleRow`, `TariffRulesDao`. Каждый DAO-вызов выполняется в отдельной транзакции; запись фиксируется до запроса, проверка читает результат после завершения HTTP-операции. Бизнес-проверки находятся в тестах.

Оба набора проверяют работающее приложение. Доступ к БД меняет способ подготовки и независимой проверки, а не добавляет новую ступень пирамиды. Первые девять whitebox-сценариев повторяют прежние CRUD-сценарии; ещё три добавлены по запросу для обратного пути и списка. Область этого дополнения — `/tariffs/rules` и `/tariffs/rules/{id}`: GET, POST, PUT, DELETE. Запросы наценки и Kafka сюда не входят.

| ID | Подготовка, действие, независимый результат | Метод |
| --- | --- | --- |
| TAR-CRUD-001-WHITE | Подготовить условия → POST → SQL: одна строка, все поля, версия 1 и соответствие ответу | shouldCreateTariffRuleInDatabase |
| TAR-CRUD-002-WHITE | Подготовить строку → INSERT → GET по идентификатору: все условия совпадают | shouldReadTariffRulePreparedInDatabase |
| TAR-CRUD-003-WHITE | INSERT исходной строки → подготовить новые условия → PUT → SQL: новые поля, тот же идентификатор, версия 2 | shouldReplaceTariffRuleInDatabase |
| TAR-CRUD-004-WHITE | INSERT → DELETE через HTTP → SQL: строки нет → GET: NOT_FOUND | shouldDeleteTariffRuleFromDatabase |
| TAR-CRUD-005-WHITE | SQL: идентификатора нет → GET: NOT_FOUND → SQL: строки по-прежнему нет | shouldRejectReadingMissingTariffRule |
| TAR-CRUD-006-WHITE | SQL: идентификатора нет → подготовить допустимую замену → PUT: NOT_FOUND → SQL и GET: правило не создано | shouldRejectReplacingMissingTariffRule |
| TAR-CRUD-007-WHITE | SQL: идентификатора нет → DELETE: NOT_FOUND → SQL: строки нет | shouldRejectDeletingMissingTariffRule |
| TAR-CRUD-008-WHITE | SQL: город пуст → подготовить равные границы 100.00 → POST: VALIDATION_ERROR → SQL: город остался пустым | shouldRejectCreatingInvalidTariffRule |
| TAR-CRUD-009-WHITE | INSERT → подготовить равные границы 100.00 → PUT: VALIDATION_ERROR → SQL: полный снимок не изменился → GET: исходные условия | shouldPreserveTariffRuleAfterRejectedReplacement |
| TAR-CRUD-010-WHITE | INSERT → подготовить новые условия и версию 2 → SQL UPDATE → GET: новые условия и null верхнего предела | shouldReadTariffRuleAfterDirectDatabaseReplacement |
| TAR-CRUD-011-WHITE | INSERT → SQL DELETE → GET: NOT_FOUND | shouldRejectReadingTariffRuleDeletedDirectly |
| TAR-CRUD-012-WHITE | INSERT → GET списка: правило своего города и все его условия | shouldListTariffRulePreparedInDatabase |

Подготовка, сохранение, воздействие и проверка состояния показаны отдельными русскими шагами Allure. Данные совпадают с остальными CRUD-наборами: непродовольственные товары, RUB, 0.00–500.00, наценка 20%; замена — продовольственные товары, от 5.00 без верхнего предела, наценка 30%. У каждого теста отдельный город `WHT-UUID`; очистка через SQL удаляет только строки этого города, включая записи после промежуточного падения. Таблицы и volumes не пересоздаются. Чтение списка ограничено контрактом приложения: при превышении 1000 правил API возвращает ошибку; тесты не обходят это ограничение.

Запуск на JDK 21 из корня:

```powershell
# Поднять приложение со штатными зависимостями, если оно ещё не работает
docker compose up -d --build --wait
# Только независимые API↔БД проверки
.\e2e-tests\gradlew.bat -p e2e-tests test --tests org.golenev.tests.backend.whitebox.TariffCrudDatabaseApiTest
# Оба набора
.\e2e-tests\gradlew.bat -p e2e-tests test --tests org.golenev.tests.backend.blackbox.TariffCrudApiTest --tests org.golenev.tests.backend.whitebox.TariffCrudDatabaseApiTest
```

HTTP-адрес задаётся `PYRAMID_TARIFFS_URL` либо `E2E_TARIFFS_URL`; порт PostgreSQL — `E2E_POSTGRES_PORT` (по умолчанию 34567), база `tariffs_db`. Эти адреса должны указывать на один экземпляр TARIFFS и его базу. Подключение использует штатную роль `tariffs_app` существующего DbFactory.

### Проверка дополнения, 9 октября 2026

Совместный `gradlew.bat -p e2e-tests --offline test` с двумя указанными фильтрами — **21/21**, без ошибок и пропусков: 9 blackbox и 12 whitebox. JDK 21, существующие контейнеры `shop-runtime-postgres-1`, `shop-runtime-redis-1`, `shop-runtime-tariffs-service-1`; PostgreSQL 34567, TARIFFS 6790. После отказа соединений в первом запуске остановленные контейнеры запущены без пересоздания данных. TARIFFS и зависимости прошли healthcheck.

Проверены фактические Allure JSON: 21 успешный результат, уникальные стабильные ID, подготовка и маршруты, вложенные HTTP/SQL-операции и файлы вложений. Независимая SQL-проверка подтвердила отсутствие строк всех 12 городов whitebox-прогона после очистки. Blackbox-файл отличается от прежнего только строкой package. Контрактные, Java- и защищённые E2E-тесты не изменены и повторно не запускались; весь Kotlin-модуль компилируется.

## API и PostgreSQL Testcontainers в каждом сервисном модуле

Существующие Java-тесты разнесены по назначению внутри `pyramid`: `logic` — отдельные функции; `module` — Mockito; `http` — учебный клиент с WireMock; `database` — сервис и SQL без MVC. Перенос меняет только package и путь, ID и сценарии сохраняются. Классы, которых прежде не было в STORE и WAREHOUSE, не объявляются существующими.

В каждом сервисе добавлен `pyramid.api_database`: настоящий Spring MVC, контроллеры и обработчики ошибок, production-сервисы и миграции Flyway, настоящая PostgreSQL в отдельном контейнере `postgres:16-alpine`. MockMvc выполняет маршрутизацию, чтение запроса, сериализацию и обработку ошибок без TCP-порта. Это интеграционные проверки API и БД одного сервиса; отдельный контейнер базы не превращает их в unit-тесты и не заменяет запуск развёрнутого приложения.

Изменения фиксируются до запроса. После операций API тест независимо читает базу. Обратный путь проверяет, как API отражает прямое изменение данных. STORE выполняет сценарии по очереди в собственном контейнере и очищает изменяемые данные S-1 между ними. Гонки внутри одного теста по-прежнему запускаются параллельно. WAREHOUSE выдаёт поставке уникальный ID и очередной номер приёмки, затем удаляет только данные этой поставки. Справочники S-1 и S-2 сохраняются. TARIFFS использует отдельные тестовые города. Эти тесты не затрагивают базы Docker Compose.

| Сервис | Новый API-класс | Сценариев | Область |
| --- | --- | --- | --- |
| STORE | [StoreApiDatabaseTest](../store-service/src/test/java/com/shop/store/pyramid/api_database/StoreApiDatabaseTest.java) | 15 API и 12 JPA | Список магазинов, каталог, корзина, оформление, идемпотентность, хранение и конкуренция |
| TARIFFS | [TariffApiDatabaseTest](../tariffs-service/src/test/java/com/tariffs/pyramid/api_database/TariffApiDatabaseTest.java) | 29 | CRUD, прямые UPDATE/DELETE с последующим GET, чтение списка, повторный запрос наценки, все типы и диапазоны цен двух городов |
| WAREHOUSE | [WarehouseApiDatabaseTest](../warehouse-service/src/test/java/com/shop/warehouse/pyramid/api_database/WarehouseApiDatabaseTest.java) | 9 API и 1 проверка БД | Чтение поставки, повтор расчёта, чужие записи, конфликт POSTED, срок захвата и неизменность городов |

WAREHOUSE не предоставляет PUT и DELETE для поставок. Тесты этого уровня подготавливают состояние через SQL и читают его через GET. Kafka, фоновые обработчики и соседние сервисы не запускаются. Отказ до отправки неверного UUID отдельно проверяет `DeliveryProductTest.rejectsInvalidProductIdBeforePublishing`. Путь через `POST /technical/deliveries` с реальной Kafka проверяют браузерные сценарии. TARIFFS использует настоящий сервис расчёта и PostgreSQL.

### ID новых сервисных проверок

| ID | Проверяемое поведение | Метод |
| --- | --- | --- |
| STORE-API-DB-001 | созданная корзина сохраняется открытой с версией 0 | createsCart |
| STORE-API-DB-002 | корзина из SQL читается с позицией и точной суммой | readsPreparedCart |
| STORE-API-DB-003 | изменение количества позиции фиксируется без резервирования остатка | updatesLine |
| STORE-API-DB-004 | удаление позиции фиксируется с однократным увеличением версии | deletesLine |
| STORE-API-DB-005 | чтение отсутствующей корзины не создаёт строку | rejectsMissingCart |
| STORE-API-DB-006 | изменение отсутствующей корзины отклоняется без записи позиции | rejectsMissingUpdate |
| STORE-API-DB-007 | удаление отсутствующей позиции сохраняет версию корзины | rejectsMissingDelete |
| STORE-API-DB-008 | нулевое количество отклоняется без изменения корзины | rejectsInvalidQuantity |
| STORE-API-DB-009 | устаревшая версия отклоняется без изменения позиции | rejectsStaleVersion |
| STORE-API-DB-010 | прямое изменение позиции становится видимым при чтении | readsDirectlyUpdatedLine |
| STORE-API-DB-011 | прямое удаление позиции становится видимым при чтении | readsDirectlyDeletedLine |
| STORE-API-DB-012 | каталог возвращает все поля подготовленного остатка | readsPreparedCatalog |
| STORE-API-DB-013 | оформление сохраняет заявку и расход в одной транзакции | acceptsCart |
| STORE-API-DB-014 | повтор оформления возвращает ту же заявку без нового расхода | replaysAcceptedCart |
| STORE-API-DB-015 | настройки возвращают оба магазина, а остаток Москвы не попадает в каталог Петербурга | showsBothStoresRegardlessOfStock |
| STORE-JPA-012 | база запрещает удаление магазина даже без связанных товаров | protectsStoreWithoutStock |
| TAR-CRUD-001-API-DB | создание сохраняет все колонки версии 1 | createsRule |
| TAR-CRUD-002-API-DB | подготовленная строка читается через контроллер | readsRule |
| TAR-CRUD-003-API-DB | замена фиксирует новые условия и версию 2 | replacesRule |
| TAR-CRUD-004-API-DB | удаление убирает строку и делает правило недоступным | deletesRule |
| TAR-CRUD-005-API-DB | чтение отсутствующего правила отклоняется без создания строки | rejectsMissingRead |
| TAR-CRUD-006-API-DB | замена отсутствующего правила отклоняется без создания строки | rejectsMissingUpdate |
| TAR-CRUD-007-API-DB | удаление отсутствующего правила отклоняется без создания строки | rejectsMissingDelete |
| TAR-CRUD-008-API-DB | пустой диапазон не создаёт правило | rejectsInvalidCreate |
| TAR-CRUD-009-API-DB | отказ замены сохраняет все исходные колонки | rejectsInvalidUpdate |
| TAR-CRUD-010-API-DB | прямые изменения SQL становятся видимыми через GET | readsDirectUpdate |
| TAR-CRUD-011-API-DB | прямое удаление SQL становится видимым через GET | readsDirectDelete |
| TAR-CRUD-012-API-DB | список содержит все поля подготовленного правила | listsPreparedRule |
| TARIFF-QUOTE-001 | Ставка и версия меняются сразу после изменения правила в БД, удаление даёт 404 | quotesCurrentRuleOnEveryRequest |
| WH-API-DB-001 | подготовленная поставка читается со всеми исходными полями | readsPreparedDelivery |
| WH-API-DB-002 | повтор расчёта фиксирует немедленную попытку в базе данных | schedulesRetry |
| WH-API-DB-003 | чтение отсутствующей поставки не создаёт запись | rejectsMissingRead |
| WH-API-DB-004 | повтор отсутствующей поставки не создаёт запись | rejectsMissingRetry |
| WH-API-DB-005 | повтор уже оприходованной поставки отклоняется без изменения | rejectsPostedRetry |
| WH-API-DB-006 | повтор расчёта сохраняет действующую аренду попытки | preservesLeaseOnRetry |
| WH-API-DB-007 | прямое изменение строки поставки видно при чтении | readsDirectUpdate |
| WH-API-DB-008 | прямое удаление поставки делает её недоступной | rejectsDirectDelete |
| WH-API-DB-009 | поставка чужого магазина не раскрывается | rejectsOtherStore |
| WH-DB-001 | счётчик приёмки изменяем, замена города запрещена | protectsCitiesWhileAllowingDeliverySequence |

Все новые тесты и явно объявленные методы сопровождаются Javadoc: исходное состояние, действие и инвариант. Это Java-интеграционные тесты JUnit; Allure-обвязка Kotlin E2E в них не переносится.

Запуск из корня на JDK 21 при работающем Docker:

```shell
# Только новые API↔БД проверки всех трёх сервисов
mvn -pl store-service,tariffs-service,warehouse-service -Dgroups=api-database test
# Весь Java-набор, включая контрактный модуль и прежние уровни
mvn clean verify
```

Ниже приведён результат этапа от 9 октября 2026 года. [Состав проверок для V5](#состав-проверок-для-v5) учитывает последующие изменения.

Проверка сервисного дополнения 9 октября: полный `mvn clean verify` на JDK 21 — **133/133**, без ошибок и пропусков. В том числе 35 новых API↔PostgreSQL проверок (STORE 14, TARIFFS 12, WAREHOUSE 9), 62 неизменённых контракта и 36 прежних сервисных проверок. Для шести перенесённых классов подтверждено, что изменилась только строка package. Production и Kotlin E2E не изменены; Kotlin-прогон повторно не запускался. Фактическая команда использовала `-o -B -ntp -s target/service-api-maven-settings.xml` и заполненный кеш; локальный пустой settings не входит в Git.
