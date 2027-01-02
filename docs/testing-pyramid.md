# Пирамида тестирования магазина

[Как выбрать проверки](test-design.md) · [Таблицы по функциям](test-scenarios.md) · [Бизнес-правила](business-rules.md) · [CASES-01–38](../CASES.md#сценарии) · [Запуск](#запуск)

Это указатель по исходникам. Номера В1, Т1, Н2 и другие ведут к строкам таблиц. Номера CASES относятся к поведению магазина, Allure ID к четырём сквозным тестам. Один метод с несколькими наборами данных даёт несколько запусков. Состав тестов и результаты прогона учитываем отдельно.

**Попробуйте на примере корзины.** В магазине осталось пять кусков мыла. Покупатель хочет положить в корзину шесть. В [Р2](test-scenarios.md#изменение-корзины) разбираем, зачем для одного отказа нужны два теста.

1. В `CartComponentTest.refusesExcessWithoutChangingVersion` магазин отказывает покупателю. Если до отказа магазин попытается изменить корзину, тест заметит вызов репозитория. После отката транзакции в базе уже не будет следов этой попытки.
2. В `StoreApiDatabaseTest.independentCartsCanEachHoldTheFullStock` читаем обе корзины из PostgreSQL. В каждой по пять кусков мыла, в продаже по-прежнему пять. После отказа версия корзины осталась прежней.

Что увидит покупатель, когда товар закончится? В [Б3](test-scenarios.md#покупка-в-браузере) покупаем последние пять кабелей, открываем новую корзину в браузере и проверяем, что кнопка «В корзину» недоступна.

## Вход администратора

Для [сценариев входа](test-scenarios.md#вход-администратора) проверяем разные границы. В [ShopJwtTest](../shop-security/src/test/java/com/shop/security/ShopJwtTest.java) проверяем токены без сервисов. [StoreSecurityTest](../store-service/src/test/java/com/shop/store/pyramid/module/StoreSecurityTest.java), [WarehouseSecurityTest](../warehouse-service/src/test/java/com/shop/warehouse/pyramid/module/WarehouseSecurityTest.java) и [TariffSecurityTest](../tariffs-service/src/test/java/com/tariffs/pyramid/module/TariffSecurityTest.java) пропускают запросы через Spring Security. В `StoreApiDatabaseTest.keepsAdminOnRestart` хеш и блокировку читаем из PostgreSQL. В `DeliveryPricingHttpTest` проверяем токен в реальном HTTP-запросе WAREHOUSE.

## Unit / Pure Functions

В сервисах используем тег `unit`. Передаём значения прямо функции, проверяем точный результат или отказ. У нескольких функций нет публичного метода, поэтому тест вызывает их через `ReflectionUtils`. При переименовании такого метода потребуется изменить и тест.

- [StorePureLogicTest](../store-service/src/test/java/com/shop/store/pyramid/logic/StorePureLogicTest.java) проверяет цену `100.05`, ноль и лишнюю цифру после запятой.
- [WarehousePureLogicTest](../warehouse-service/src/test/java/com/shop/warehouse/pyramid/logic/WarehousePureLogicTest.java) проверяет пробел в идентификаторе и длины 64 и 65 символов.
- [TariffPureLogicTest](../tariffs-service/src/test/java/com/tariffs/pyramid/logic/TariffPureLogicTest.java) проверяет запись нулевой ставки, удаление лишних нулей и сохранение шести значимых знаков (Н1).
- [common.test.js](../ui-tests/common.test.js) вызывает функции формы поставщика без браузера (В1, В2).

**Что доказывают контракты.** В отдельном модуле [EventContractTest](../contract-tests/src/test/java/com/shop/contracts/EventContractTest.java) и [HttpContractTest](../contract-tests/src/test/java/com/shop/contracts/HttpContractTest.java) проверяют [примеры и описания v1](../contract-tests/contracts/README.md) локально. Если убрать `deliverySequence` из примера, схема должна его отклонить. Чтобы убедиться, что STORE применит приходы в правильном порядке, нужен К2. В состав запуска по тегам сервисов модуль контрактов не входит.

## Component

Тег `component`. Запускаем код, который разбирает запрос и решает, что делать дальше. Ответы других сервисов и репозиториев задаём в тесте. Docker не нужен.

- [DeliveryProductTest](../warehouse-service/src/test/java/com/shop/warehouse/pyramid/logic/DeliveryProductTest.java) проверяет UUID, тип и количество до отправки, отличает ошибку строки от неверной версии сообщения и ключа (В1, В3, В4, П2, П3).
- [DeliveryPricingComponentTest](../warehouse-service/src/test/java/com/shop/warehouse/pyramid/module/DeliveryPricingComponentTest.java) при отказе на втором товаре проверяет, что WAREHOUSE назначает повтор и не пытается провести часть поставки (Ц3).
- [TariffComponentTest](../tariffs-service/src/test/java/com/tariffs/pyramid/module/TariffComponentTest.java) вызывает контроллер через MockMvc. Проверяет выбор ошибки при 0 и 2 совпадениях, ставку при 1, отказ хранилища, проверку диапазона и команды репозиторию при 999 и 1000 правилах (В4, Т1–Т5, Н2, Н6).
- [ShopCodecTest](../store-service/src/test/java/com/shop/store/pyramid/logic/ShopCodecTest.java) проверяет разбор JSON, типы и ограничения вложенных полей, время, суммы, дубли и контрольную сумму поставки (В4, К1–К3, Р1). Готовая модель скрыла бы разницу между числом и строкой в запросе.
- [CartComponentTest](../store-service/src/test/java/com/shop/store/pyramid/module/CartComponentTest.java) проверяет команды на изменение количества при остатке пять и отказ при закрытой корзине (Р2, О5).

## Component-Integration

Тег `component-integration`. Для проверки запроса к сервису тарифов нужен HTTP-клиент, для проверки списания товара нужна база магазина.

### HTTP без БД

[DeliveryPricingHttpTest](../warehouse-service/src/test/java/com/shop/warehouse/pyramid/http/DeliveryPricingHttpTest.java) запускает локальный сервер на свободном порту. Настоящий `TariffClient` WAREHOUSE отправляет запрос для каждой строки, читает ставку и версию, округляет цену и обрабатывает ошибки (Ц1, Ц2, Ц5). Сервер задаёт ответы. В этом тесте не выполняется SQL выбора наценки, цены проверяются перед передачей на сохранение.

### PostgreSQL в Testcontainers

Сервисы используют отдельные базы `postgres:16-alpine` с миграциями Flyway. MockMvc выполняет маршрутизацию и преобразование JSON без сетевого порта. При проверке записи после окончания транзакции читаем состояние заново. Чтобы воспроизвести одновременную покупку последней единицы товара, блокируем строку остатка и ждём, пока оба запроса встанут в очередь. Вызов обработчика с входным JSON не подтверждает доставку через Kafka.

- [TariffApiDatabaseTest](../tariffs-service/src/test/java/com/tariffs/pyramid/api_database/TariffApiDatabaseTest.java) проверяет 15 начальных диапазонов каждого города, пересечение диапазонов и чтение после PUT и DELETE. Отдельный код города изолирует изменения от исходных ставок (Т1–Т5, Н2–Н5).
- [WarehouseApiDatabaseTest](../warehouse-service/src/test/java/com/shop/warehouse/pyramid/api_database/WarehouseApiDatabaseTest.java) проверяет чтение поставки по номеру и повторный расчёт. Пока первый обработчик занят, повторный запрос не должен передать расчёт другому. Отдельный тест проверяет, что в базе можно увеличить счётчик поставок, но нельзя сменить город магазина (П4, Ц4).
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

Один стенд с браузером, тремя сервисами, их базами и Kafka. [Четыре сценария Б1–Б4](test-scenarios.md#покупка-в-браузере) показывают совместную работу магазина. [Пробелы и ограничения](test-scenarios.md#где-заканчиваются-доказательства) включают перезапуски, сбои отправки и независимость двух браузерных сессий.

## Структура автотестов на Kotlin

В 162 проверяем вход через форму. В начале `shouldPublishEveryLineOfUiOrderWithDifferentTariffs` тест открывает защищённую главную страницу, проверяет переход на страницу входа, вводит `admin` и пароль, нажимает «Войти». После возврата на главную проверяет кнопку «Выйти». Все действия видны в методе теста. [LoginPage](../e2e-tests/src/main/kotlin/org/golenev/ui/pages/LoginPage.kt) хранит элементы страницы.

В 150, 165 и 151 вход служит подготовкой к покупке. Перед каждым сценарием `HtmlE2ETest.prepareSession` получает через [API STORE](#вход-через-rest-assured) новую cookie и устанавливает её в браузере. Каждый тест может выполняться отдельно от 162. Всем четырём нужен действующий пароль администратора в `SHOP_ADMIN_PASSWORD`.

В 162 обе поставки отправляем через форму, товары добавляем в корзину на странице каталога. В 150, 165 и 151 все поставки и [подготовку корзины](#подготовка-корзины-через-rest) выполняем через REST. Во всех четырёх сценариях покупатель оформляет заявку в браузере. Ожидаемые цены заданы по [начальным ставкам](business-rules.md#категории-и-наценки) для `NON_FOOD` в Москве.

| Allure ID | Сценарий | Что подтверждает результат |
| --- | --- | --- |
| 162 | Два товара с разными наценками | Оба товара относятся к `NON_FOOD`. Кабель закупили за 100 ₽, на витрине он стоит 120 ₽. Адаптер закупили за 500 ₽, на витрине он стоит 625 ₽. До оформления в каталоге и БД 10 кабелей и 4 адаптера, после оформления остаются 8 и 3. В Kafka сверяем обе позиции и сумму 865 ₽. |
| 150 | Изменение цены до и после покупки | В корзине два кабеля по 120 ₽. После второй поставки в магазине десять кабелей по 240 ₽. Покупатель оформляет заявку на 480 ₽. После третьей поставки в продаже девять кабелей по 360 ₽. В оформленной заявке по-прежнему 480 ₽. |
| 165 | Покупка всего остатка | Покупатель забрал последние пять кабелей за 600 ₽ и открыл новую корзину. Кабель всё ещё виден в каталоге, но выбрать количество и нажать «В корзину» нельзя. |
| 151 | Покупатель не увидел подтверждения | Магазин уже списал один кабель из пяти. Покупатель обновляет страницу. Браузер повторяет запрос с тем же ключом и показывает номер первой заявки. В базе одно списание, в продаже осталось четыре кабеля. |

### Где искать код сценария

Слой `*Steps` агрегирует семантически близкие действия в одну законченную операцию, которая не зависит от предусловий конкретной группы тестов. Шаг задаёт порядок вызовов, передаёт данные между ними и проверяет только условия, необходимые для продолжения.

Приватный метод `*Template` объединяет действия и данные, которые задают исходное состояние для группы сценариев одного тестового класса. Шаблон размещают внутри этого класса. Выбор между шагом и шаблоном зависит от назначения операции и не меняется с числом вызовов.

В `src/test/kotlin/org/golenev/tests` выбирайте пакет по проверяемой области. В `*Test.kt` находятся сценарии, методы жизненного цикла JUnit и приватные методы `*Template`. Бизнес-результат проверяем в самом сценарии или в `*Assertions.kt`. Если последовательность действий понятна в тесте или в `@BeforeEach`, вызываем шаги там напрямую. Блок [`step`](../e2e-tests/src/main/kotlin/org/golenev/utils/AllureStep.kt) задаёт подпись в Allure и сам по себе не требует отдельной функции.

Все `*Steps.kt` находятся непосредственно в `src/main/kotlin/org/golenev/restapi` модуля `e2e-tests`. Функции сгруппированы по областям магазина. Шаги могут работать с браузером и вызывать HTTP DAO из `restapi/endpoints`. Результат шага доступен сценарию в `src/test`.

| Область | Действия | Проверки |
| --- | --- | --- |
| Вход | В [AuthSteps.kt](../e2e-tests/src/main/kotlin/org/golenev/restapi/AuthSteps.kt) функция `requestAdminAccess` получает cookie администратора, а `installStoreCookie` устанавливает её в браузере | Проверки ответов STORE входят в подготовку. Проверка входа через форму остаётся в 162 |
| Корзина | В [HtmlE2ETest](../e2e-tests/src/test/kotlin/org/golenev/tests/cart/HtmlE2ETest.kt) шаблон `prepareCartTemplate` задаёт условия покупки. В [CartSteps.kt](../e2e-tests/src/main/kotlin/org/golenev/restapi/CartSteps.kt) шаг `createCartWithItem` наполняет корзину через REST, `openPreparedCart` открывает её в браузере, а `openNewCart` нажимает кнопку новой корзины | [CartAssertions.kt](../e2e-tests/src/test/kotlin/org/golenev/tests/cart/CartAssertions.kt) сверяет строку, итог и состояние новой корзины |
| Поставка | В [DeliverySteps.kt](../e2e-tests/src/main/kotlin/org/golenev/restapi/DeliverySteps.kt) шаг `publishDelivery` отправляет через API STORE каждую поставку из 150, 165 и 151 | После HTTP 202 можно ждать приход в STORE |
| Каталог | В [CatalogSteps.kt](../e2e-tests/src/main/kotlin/org/golenev/restapi/CatalogSteps.kt) шаг `awaitStockIncrease` ждёт роста остатка через API STORE | [CatalogAssertions.kt](../e2e-tests/src/test/kotlin/org/golenev/tests/catalog/CatalogAssertions.kt) сверяет данные карточки и доступность покупки на странице |
| Заявка | [OrderSteps.kt](../e2e-tests/src/main/kotlin/org/golenev/restapi/OrderSteps.kt) оформляет корзину в браузере и читает ответ магазина | [OrderAssertions.kt](../e2e-tests/src/test/kotlin/org/golenev/tests/order/OrderAssertions.kt) сверяет поля события Kafka и каждой позиции с ожиданиями из 162 |

Почему подготовка корзины находится в тестовом классе? Для 150, 165 и 151 нужны пять кабелей по закупочной цене 100 ₽ и цене на витрине 120 ₽. Эти условия задаёт `prepareCartTemplate(quantity)`. Каждый сценарий указывает, сколько кабелей положить в корзину, и получает [PreparedCart](../e2e-tests/src/main/kotlin/org/golenev/commondto/PreparedCart.kt) со строкой первой поставки, номером позиции каталога и номером корзины. Например, для 165 важно, что пять купленных кабелей составляют весь остаток.

Чтобы открыть новую корзину в каталоге, не нужно знать цену и количество кабелей. Поэтому даже при единственном вызове в 165 шаг `openNewCart` остаётся в `CartSteps.kt`. Функция `checkNewCart` сравнивает номер новой корзины с предыдущим и проверяет, что корзина открыта и пуста. Повторный вызов проверки не создаёт ещё одну корзину. [Критерии ревью](../AGENTS.md#ревью-кода) учитывают границы функций и пользу обёрток.

- [UiOrderKafkaE2ETest](../e2e-tests/src/test/kotlin/org/golenev/tests/order/UiOrderKafkaE2ETest.kt) проверяет сценарий 162. Тест начинает читать Kafka после входа и до первой поставки. Он находит `OrderSubmitted` по номеру заявки из ответа браузеру. Если проверить только конечные остатки, можно пропустить списание в момент добавления товаров в корзину.
- [HtmlE2ETest](../e2e-tests/src/test/kotlin/org/golenev/tests/cart/HtmlE2ETest.kt) проверяет 150, 165 и 151. Чтобы покупатель не увидел подтверждения в сценарии 151, прокси подменяет ответ магазина. Так мы проверяем, сохранил ли браузер ключ запроса после перезагрузки.
- [BrowserTest](../e2e-tests/src/test/kotlin/org/golenev/tests/BrowserTest.kt) перед каждым сценарием вызывает [DriverConfig](../e2e-tests/src/main/kotlin/org/golenev/ui/config/DriverConfig.kt), после него закрывает браузер и освобождает обработчик Allure. В базовом классе входа нет.
- [CatalogPage](../e2e-tests/src/main/kotlin/org/golenev/ui/pages/CatalogPage.kt) открывает и обновляет каталог. [ProductCard](../e2e-tests/src/main/kotlin/org/golenev/ui/components/ProductCard.kt) выбирает количество и добавляет товар. [Cart](../e2e-tests/src/main/kotlin/org/golenev/ui/components/Cart.kt) находит [CartItem](../e2e-tests/src/main/kotlin/org/golenev/ui/components/CartItem.kt) по номеру позиции `stockItemId`. В 162 проверяем, что два кабеля за 240 ₽ и адаптер за 625 ₽ показаны каждый в своей строке. Одной верной суммы 865 ₽ для этого недостаточно.
- [Прокси](../e2e-tests/src/main/kotlin/org/golenev/ui/config/ProxyConfig.kt) читает `cartId` из ответа на создание корзины браузером в 162 и при открытии второй корзины в 165. В 162 он получает номер заявки из ответа на оформление. В 151 он сохраняет исходный ответ на оформление до подмены. Номер из ответа сверяем с записью о списании и с номером на странице после перезагрузки.
- [DbFactory](../e2e-tests/src/main/kotlin/org/golenev/db/DbFactory.kt) подключается к STORE. `InventoryDao` ищет остаток по магазину и UUID товара, `StockExpensesDao` читает списания по идентификатору позиции. В БД тесты только читают данные. Для каждой поставки новый `deliveryId` формирует либо форма поставщика в 162, либо REST-клиент теста. Поставки, корзины и заявки сохраняются после прогона.

### Презумпция доверия к Steps и DAO

Читая сценарий, мы исходим из того, что шаг выполняет заявленное действие, а DAO возвращает фактические данные. **Внутри `*Steps.kt` и DAO не должно быть бизнес-проверок, которые при несовпадении выбрасывают `AssertionError`.** Шаг может вернуть промежуточный объект. Тест задаёт ожидаемые значения и проверяет нужные поля прямо в сценарии или с помощью отдельной функции из `*Assertions.kt`.

В 162 шаг `submitOrder` возвращает объект `Submission` из ответа STORE. Магазин уже принял заявку, даже если статус публикации пока `PENDING`. Поэтому сам сценарий отдельным шагом проверяет, что на странице появился статус `PUBLISHED`. По `submissionId` тест находит сообщение в Kafka и передаёт его вместе с `Submission` в `checkEnvelope`. Эта функция сверяет магазин и корзину в ответе с условиями покупки, а идентификаторы и время в Kafka с данными ответа.

При подготовке корзины в 150, 165 и 151 нам нужны номер и версия из ответа на создание. С ними добавляем товар. После успешного `PUT` можно открыть корзину по её номеру. Тело ответа `PUT` больше не понадобится. Поэтому не проверяем его поля в шаге и не переносим эти сравнения в тест. Покупатель увидит состав и сумму при открытии страницы.

Проверки самого API есть в [StoreApiDatabaseTest](../store-service/src/test/java/com/shop/store/pyramid/api_database/StoreApiDatabaseTest.java). Например, `createsCart` сверяет начальную версию и состояние новой корзины. В `updatesLine` после `PUT` сверяем версию 1 в ответе и в PostgreSQL. Эти тесты обращаются к STORE через MockMvc. Они не вызывают Kotlin-клиент из `e2e-tests`.

В [сценарии 151](../e2e-tests/src/test/kotlin/org/golenev/tests/cart/HtmlE2ETest.kt) покупатель повторяет оформление после потери ответа. По коду сценария должно быть видно, где мы убеждаемся, что магазин списал один кабель ровно один раз.

- [StockExpensesDao](../e2e-tests/src/main/kotlin/org/golenev/db/tables/stockExpenses/StockExpensesDao.kt) возвращает все найденные списания. Если их два, тест должен получить обе записи. HTTP DAO по той же причине возвращает исходный ответ сервиса даже при отказе.
- В [AuthSteps.kt](../e2e-tests/src/main/kotlin/org/golenev/restapi/AuthSteps.kt) проверка `loginResponse.statusCode.shouldBe(204)` нужна для продолжения входа. При отказе нет новой cookie для браузера. Здесь допустим `AssertionError` от Kotest.
- В самом тесте до перезагрузки `rows.shouldHaveSize(1)` и `row.quantity.shouldBe(1)` проверяют число списаний и количество товара. После повтора тест сравнивает весь список с первой записью. Если вызывать DAO без этих сравнений, из одного факта успешного чтения нельзя узнать, было ли повторное списание.

Граница определяется смыслом проверки. Если сценарий проверяет отказ во входе, ожидаемый HTTP 401 задаёт сам тест. Он вызывает `StoreServiceDao.login` напрямую. Шаг успешного входа остановился бы на ожидании 204 ещё до проверки отказа.

### Вход через REST Assured

В 150, 165 и 151 один [вход через API](../contract-tests/contracts/README.md#вход-администратора) даёт доступ и браузеру, и REST-клиенту текущего теста.

Каждый метод [StoreServiceDao](../e2e-tests/src/main/kotlin/org/golenev/restapi/endpoints/StoreServiceDao.kt) отправляет один запрос и возвращает исходный `Response` независимо от HTTP-статуса. [RequestSpecifications.store()](../e2e-tests/src/main/kotlin/org/golenev/restapi/config/RequestSpecifications.kt) создаёт для него отдельную спецификацию с адресом STORE, настройками JSON и таймаутами. Перенаправления отключены, поэтому тест получает первый ответ сервиса.

В [HtmlE2ETest](../e2e-tests/src/test/kotlin/org/golenev/tests/cart/HtmlE2ETest.kt) метод `prepareSession` с `@BeforeEach` напрямую вызывает две функции из [AuthSteps.kt](../e2e-tests/src/main/kotlin/org/golenev/restapi/AuthSteps.kt). В отчёте Allure они составляют один шаг.

```kotlin
step("Входим через API STORE и передаём cookie администратора в браузер") {
    val access = requestAdminAccess()
    installStoreCookie(access)
    accessToken = access.value
}
```

1. Функция `requestAdminAccess` читает пароль из `SHOP_ADMIN_PASSWORD` и вызывает `StoreServiceDao.getCsrf()`. После проверки HTTP 200 от `GET /auth/csrf` извлекает cookie `XSRF-TOKEN` и поле `token` из JSON.
2. Тест передаёт полученные cookie и токен вместе с логином и паролем в `StoreServiceDao.login(...)`. В `POST /auth/login` DAO отправляет cookie `XSRF-TOKEN`, значение `token` в заголовке `X-XSRF-TOKEN` и учётные данные в теле запроса.
3. Тест проверяет HTTP 204, извлекает cookie `SHOP_ACCESS` и проверяет, что её значение непустое. Статусы и данные ответов проверяются матчерами Kotest. Если STORE вернул 401, в отчёте будет виден фактический статус. Если вернул 204 без cookie, упадёт проверка наличия `SHOP_ACCESS`.
4. Функция `installStoreCookie` открывает общедоступный `/shop.css` на том же адресе STORE и устанавливает через WebDriver `Cookie(access.name, access.value)`. Для входа нужны только имя и значение `SHOP_ACCESS`. В этих трёх сценариях тест не переносит и не проверяет атрибуты cookie из ответа STORE. Срок действия JWT по-прежнему проверяет STORE.

В запросах подготовки REST-клиент передаёт тот же JWT в заголовке `Authorization` по схеме Bearer. Второго входа нет. Если сломается кнопка «Войти», это обнаружит 162. Если STORE отклонит пароль, остановятся все четыре сценария.

В 151 и 162 тесты читают [Submission](../e2e-tests/src/main/kotlin/org/golenev/commondto/Submission.kt) из ответа STORE на оформление через браузер. Дополнительного запроса к API для чтения заявки нет.

### Подготовка корзины через REST

В 151 нам нужно увидеть, как браузер повторит оформление после потери ответа. Если бы тест начинался с заполнения формы поставщика, сбой её кнопки остановил бы сценарий до покупки. Поэтому `prepareCartTemplate(quantity)` в 150, 165 и 151 выполняет три действия без браузера.

1. Отправляет в `POST /warehouse/technical/deliveries` через STORE поставку пяти кабелей по 100 ₽ с новым UUID товара. Ответ `202 PUBLISHED` подтверждает отправку события в Kafka. Даже статус `POSTED` в WAREHOUSE ещё не гарантирует, что товар доступен в магазине.
2. Вызывает `awaitStockIncrease`. Шаг читает `GET /stores/S-1/catalog` и ждёт, пока остаток товара с нужным UUID превысит ноль. Из того же ответа он берёт `stockItemId`.

   Утилита [`untilAsserted`](../e2e-tests/src/main/kotlin/org/golenev/utils/AwaitUtils.kt) запускает проверку в потоке теста через 2 секунды и с тем же интервалом повторяет её при `AssertionError`. На ожидание отведено 120 секунд. При таймауте утилита сохраняет сообщение шага и причину ошибки. Если STORE отвечает кодом, отличным от 200, шаг выходит из ожидания и сразу проверяет статус. Ошибки чтения ответа тоже прерывают подготовку без повторного запроса.

3. Создаёт корзину через `POST /stores/S-1/carts`. Из ответа с кодом 201 берёт `cartId` и текущую версию. Передаёт количество и эту версию в `PUT /stores/S-1/carts/{cartId}/items/{stockItemId}`. После HTTP 200 возвращает сценарию данные первой поставки, номер позиции и номер корзины.

Затем сценарий вызывает `openPreparedCart`. В текущую вкладку STORE он один раз записывает выбор магазина и номер корзины в [формате страницы](../store-service/src/main/resources/static/products.js). Без записи в `sessionStorage` страница создала бы пустую корзину. Цены, состав и остатки браузер получает от STORE. В 151 ключ и версию для повтора сохраняет сама страница при оформлении. Тест не меняет их при перезагрузке.

В 150 для обоих пополнений копируем строку первой поставки с прежними UUID и категорией товара. В каждой копии задаём количество, закупочную цену и описание. Для каждой отправки создаём новые `eventId` и `deliveryId`. Перед второй поставкой в продаже пять кабелей, перед третьей восемь. Шаг ждёт, пока остаток превысит прежнее значение. В сценарии открываем каталог в той же вкладке и сверяем точные значения на витрине. После второй поставки ждём десять кабелей по 240 ₽, после третьей девять по 360 ₽.

## Запуск

Команды выполняются из корня проекта после [согласования прогона](../AGENTS.md#тесты). Для сервисов нужны JDK 21 и Maven. При первом запуске после смены набора используйте `clean`, чтобы не запустить старые скомпилированные классы.

Для отдельных функций, локальной проверки контрактов и компонентов без Docker можно выбрать нужную команду.

```shell
mvn -pl store-service,tariffs-service,warehouse-service -am "-Dgroups=unit" clean test
npm --prefix ui-tests run test:unit
mvn -pl contract-tests clean test
mvn -pl store-service,tariffs-service,warehouse-service -am "-Dgroups=component" clean test
```

Для проверки только HTTP-клиента WAREHOUSE не требуется Docker.

```shell
mvn -pl warehouse-service -am "-Dtest=DeliveryPricingHttpTest" "-Dsurefire.failIfNoSpecifiedTests=false" clean test
```

Для уровня Component-Integration или полного набора Java нужен работающий Docker. Выберите одну команду.

```shell
mvn -pl store-service,tariffs-service,warehouse-service -am "-Dgroups=component-integration" clean test
mvn clean verify
```

Для [согласованного запуска](../AGENTS.md#тесты) четырёх E2E нужны JDK 21, Chrome и отдельный стенд с исходными тарифами. [Задайте ключ и пароль](../README.md#быстрый-запуск). В том же окне PowerShell из корня проекта выполните

```powershell
docker compose up -d --build --wait
.\e2e-tests\gradlew.bat -p e2e-tests test
```

В Linux после запуска стенда выполните `bash e2e-tests/gradlew -p e2e-tests test`. По умолчанию тесты используют STORE на `http://localhost:6789`, PostgreSQL на `localhost:34567` и Kafka на `localhost:9092`. Для настройки одного стенда используются `E2E_STORE_URL`, `E2E_POSTGRES_PORT` и `E2E_KAFKA`.

Для выборочного прогона на готовом стенде выберите одну команду. Первая запускает 150, 165 и 151, вторая только 162. В старых отчётах о прогонах встречается прежний пакет `tests.e2e_tests`.

```powershell
.\e2e-tests\gradlew.bat -p e2e-tests test --tests org.golenev.tests.cart.HtmlE2ETest
.\e2e-tests\gradlew.bat -p e2e-tests test --tests org.golenev.tests.order.UiOrderKafkaE2ETest
```

### Отчёт Allure одним файлом

Из корня проекта после прогона выполните `.\e2e-tests\gradlew.bat -p e2e-tests allureReport` в PowerShell или `bash e2e-tests/gradlew -p e2e-tests allureReport` в Linux. При первой сборке Gradle скачает генератор. Сервисы магазина и повторный запуск тестов для сборки не нужны.

Откройте `e2e-tests/build/reports/allure-single/index.html` или передайте этот файл целиком. В отчёте шаги сценария содержат действия покупателя и поставщика, а технические подробности Selenide и сообщения Kafka доступны во вложениях. В ручном запуске Shop Runtime CI артефакт `kotlin-e2e-allure` содержит HTML, а `kotlin-e2e-reports-and-diagnostics` содержит исходные результаты и диагностику.

По умолчанию в отчёт попадут все результаты из `e2e-tests/build/allure-results`. Чтобы разделить прогоны, задайте `E2E_ALLURE_RESULTS` с абсолютным путём к новой папке перед запуском тестов и сохраните то же значение при сборке отчёта. При повторной сборке HTML заменяется. Сохраните нужный файл отдельно.
