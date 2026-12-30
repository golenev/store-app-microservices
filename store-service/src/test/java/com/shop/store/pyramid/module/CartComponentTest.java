package com.shop.store.pyramid.module;

import com.shop.store.codec.ShopCodec;
import com.shop.store.dto.PutItem;
import com.shop.store.dto.Stock;
import com.shop.store.exception.ShopException;
import com.shop.store.model.CartHeader;
import com.shop.store.model.ProductType;
import com.shop.store.repository.CartRepository;
import com.shop.store.repository.InventoryRepository;
import com.shop.store.service.CartService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Clock;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

/**
 * Проверяем, когда магазин разрешает менять количество в корзине. Задаём остаток и состояние корзины, затем
 * смотрим, какие команды получил репозиторий.
 */
@Tag("component")
class CartComponentTest {
    private final CartRepository carts = mock(CartRepository.class);
    private final InventoryRepository inventory = mock(InventoryRepository.class);
    private final CartService service = new CartService(carts, inventory, Clock.systemUTC(), mock(ShopCodec.class));
    private final UUID cart = UUID.randomUUID();
    private final UUID item = UUID.randomUUID();
    private final Stock stock = new Stock(item, UUID.randomUUID().toString(), ProductType.NON_FOOD,
            "Мыло", "", "120.00", "RUB", 5);

    /**
     * Р2. Component. В магазине пять единиц. Покупатель указывает четыре или пять. По вызовам репозитория
     * сверяем количество и проверяем, что сервис попросил увеличить версию корзины. Сравнение количества с
     * остатком пройдёт, даже если сервис забудет обновить версию.
     *
     * @param quantity количество на границе запаса или на единицу меньше
     */
    @ParameterizedTest
    @ValueSource(ints = {4, 5})
    void sendsAbsoluteQuantityWithinStock(int quantity) {
        when(carts.headers("S-1", cart, true)).thenReturn(List.of(new CartHeader("OPEN", 1)));
        when(carts.headers("S-1", cart, false)).thenReturn(List.of(new CartHeader("OPEN", 2)));
        when(inventory.lockStock("S-1", item)).thenReturn(stock);

        service.put("S-1", cart, item, new PutItem(quantity, 1));

        verify(carts).putItem("S-1", cart, item, quantity);
        verify(carts).advance("S-1", cart);
    }

    /**
     * Р2. Component. Покупатель просит шесть единиц при остатке пять. Ждём отказ и сверяем вызовы репозитория.
     * Сравнение двух чисел не покажет, что до отказа сервис попытался изменить корзину или её версию. После
     * отката такой попытки в базе уже не видно.
     */
    @Test
    void refusesExcessWithoutChangingVersion() {
        when(carts.headers("S-1", cart, true)).thenReturn(List.of(new CartHeader("OPEN", 1)));
        when(inventory.lockStock("S-1", item)).thenReturn(stock);

        assertThatThrownBy(() -> service.put("S-1", cart, item, new PutItem(6, 1)))
                .isInstanceOfSatisfying(ShopException.class, error -> {
                    assertThat(error.status()).isEqualTo(409);
                    assertThat(error.code()).isEqualTo("INSUFFICIENT_STOCK");
                });
        verify(carts).headers("S-1", cart, true);
        verifyNoMoreInteractions(carts);
    }

    /**
     * О5. Component. Покупатель меняет количество в уже оформленной корзине. Подставляем статус SUBMITTED и
     * ждём немедленный отказ. Количество допустимо, поэтому его проверка не выявит, что сервис успел запросить
     * остаток или попытался изменить закрытую корзину.
     */
    @Test
    void rejectsChangesToSubmittedCart() {
        when(carts.headers("S-1", cart, true)).thenReturn(List.of(new CartHeader("SUBMITTED", 2)));

        assertThatThrownBy(() -> service.put("S-1", cart, item, new PutItem(1, 2)))
                .isInstanceOfSatisfying(ShopException.class, error -> assertThat(error.code()).isEqualTo("CART_ALREADY_SUBMITTED"));
        verify(carts).headers("S-1", cart, true);
        verifyNoMoreInteractions(carts, inventory);
    }
}
