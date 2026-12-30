import { test } from 'node:test';
import assert from 'node:assert/strict';
import { productUuid, purchasePrice } from '../store-service/src/main/resources/static/ui-common.js';

/**
 * Два варианта регистра одного кода при повторной поставке передаются как один UUID.
 * Unit / Pure Functions. Здесь мы сравниваем строки до отправки. Так видно, если при переводе в нижний регистр
 * потерялась цифра.
 */
test('код продукта сохраняет все цифры UUID', function validProductUuid() {
    const uuid = 'c0ffee00-0001-4abc-8def-1234567890ab';
    assert.equal(productUuid(uuid), uuid);
    assert.equal(productUuid(uuid.toUpperCase()), uuid);
});

/**
 * Проверяет, что некорректный код нельзя отправить или автоматически обрезать до допустимого.
 * Unit / Pure Functions. Здесь мы вызываем функцию напрямую, потому что форма могла бы заранее убрать
 * недопустимые символы.
 */
test('код продукта требует ровно пять групп UUID', function invalidProductUuid() {
    const uuid = 'c0ffee00-0001-4abc-8def-1234567890ab';
    for (const value of ['', 'P-1', '1-1-1-1-1', 'P-' + uuid, uuid + '0', ' ' + uuid,
        uuid + ' ', uuid.replaceAll('-', ''), uuid.replace('a', 'g'), uuid.replace('-', ':')]) {
        /** Передаёт текущий вариант кода в тот же валидатор, что и форма поставщика. */
        function parseInvalid() { productUuid(value); }
        assert.throws(parseInvalid, /UUID/);
    }
});

/**
 * Given decimal strings, normalization preserves huge values exactly and pads only the fractional digits.
 * Unit / Pure Functions. Здесь мы сравниваем строки, потому что преобразование большой цены в число может
 * незаметно изменить последнюю цифру.
 */
test('money stays a decimal string', function exactMoney() {
    assert.equal(purchasePrice('9007199254740993.00'), '9007199254740993.00');
    assert.equal(purchasePrice(' 100,5 '), '100.50');
    assert.equal(purchasePrice('0.01'), '0.01');
});

/**
 * Given zero, exponent, negative or excessive precision, normalization rejects input before any supplier publication.
 * Unit / Pure Functions. Здесь мы передаём неверный ввод прямо функции, чтобы исключить отказ браузера до
 * разбора цены.
 */
test('rejects invalid money', function invalidMoney() {
    for (const value of ['0', '0.00', '-1', '1e3', '1.001', '01', '100000000000000000000000000']) {
        /** Exercises the invalid string from this equivalence class without converting it to a floating-point value. */
        function invalid() { purchasePrice(value); }
        assert.throws(invalid, /цена/i);
    }
});
