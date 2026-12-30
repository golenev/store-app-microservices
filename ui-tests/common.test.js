import { test } from 'node:test';
import assert from 'node:assert/strict';
import { productUuid, purchasePrice, isDefinitiveRejection } from '../store-service/src/main/resources/static/ui-common.js';

/** После потери ответа отказ во входе не отменяет предыдущую попытку. Ключ и событие нужно оставить. */
test('Отказ в доступе сохраняет исходные данные для повтора', function retryAfterLogin() {
    assert.equal(isDefinitiveRejection(401), false);
    assert.equal(isDefinitiveRejection(403), false);
    assert.equal(isDefinitiveRejection(503), false);
    assert.equal(isDefinitiveRejection(409), true);
    assert.equal(isDefinitiveRejection(400), true);
});

/**
 * Unit / Pure Functions. Поставщик вводит один UUID строчными и заглавными буквами. Сравниваем обе строки
 * после вызова функции с исходным кодом в нижнем регистре. Одна проверка формата UUID пропустит замену
 * цифры, при которой код останется допустимым, но будет указывать на другой товар.
 */
test('Один товар сохраняет свой UUID независимо от регистра букв', function validProductUuid() {
    const uuid = 'c0ffee00-0001-4abc-8def-1234567890ab';
    assert.equal(productUuid(uuid), uuid);
    assert.equal(productUuid(uuid.toUpperCase()), uuid);
});

/**
 * Unit / Pure Functions. Поставщик пропустил дефис, добавил пробел или ошибся в символе UUID. Передаём
 * текст прямо функции формы и проверяем отказ. Если она обрежет лишнее, поставка может уйти с другим кодом.
 */
test('Форма отклоняет неполный UUID, неверные символы и лишние пробелы', function invalidProductUuid() {
    const uuid = 'c0ffee00-0001-4abc-8def-1234567890ab';
    for (const value of ['', 'P-1', '1-1-1-1-1', 'P-' + uuid, uuid + '0', ' ' + uuid,
        uuid + ' ', uuid.replaceAll('-', ''), uuid.replace('a', 'g'), uuid.replace('-', ':')]) {
        /** Передаёт текущий вариант кода в тот же валидатор, что и форма поставщика. */
        function parseInvalid() { productUuid(value); }
        assert.throws(parseInvalid, /UUID/);
    }
});

/**
 * Unit / Pure Functions. Поставщик ввёл «100,5». Функция формы должна вернуть строку 100.50. На сумме
 * 9007199254740993.00 проверяем, что при преобразовании не потерялась последняя цифра целой части.
 */
test('Форма дописывает копейки и сохраняет все цифры цены', function exactMoney() {
    assert.equal(purchasePrice('9007199254740993.00'), '9007199254740993.00');
    assert.equal(purchasePrice(' 100,5 '), '100.50');
    assert.equal(purchasePrice('0.01'), '0.01');
});

/**
 * Unit / Pure Functions. Поставщик указал нулевую или отрицательную цену, лишнюю цифру после запятой либо
 * неверный формат. Передаём исходный текст функции формы и ждём отказа. Если заранее преобразовать «1e3» в
 * число, функция получит 1000 и мы пропустим ошибку формата.
 */
test('Форма отклоняет недопустимую закупочную цену', function invalidMoney() {
    for (const value of ['0', '0.00', '-1', '1e3', '1.001', '01', '100000000000000000000000000']) {
        /** Exercises the invalid string from this equivalence class without converting it to a floating-point value. */
        function invalid() { purchasePrice(value); }
        assert.throws(invalid, /цена/i);
    }
});
