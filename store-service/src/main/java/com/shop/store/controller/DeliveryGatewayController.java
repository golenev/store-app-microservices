package com.shop.store.controller;

import com.shop.store.service.DeliveryGateway;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

/** Маршруты формы поставщика на том же сайте, что и каталог. Cookie браузера остаётся на стороне STORE. */
@RestController
@RequestMapping("/warehouse")
public class DeliveryGatewayController {
    private final DeliveryGateway gateway;

    /** Подключает передачу запросов на склад без доступа к его базе. */
    public DeliveryGatewayController(DeliveryGateway gateway) {
        this.gateway = gateway;
    }

    /** Отправляет тело поставки с проверенным JWT и возвращает ответ склада о публикации в Kafka. */
    @PostMapping(value = "/technical/deliveries", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<byte[]> publish(@RequestBody byte[] event, @AuthenticationPrincipal Jwt jwt) {
        return gateway.publish(event, jwt.getTokenValue());
    }

    /** Возвращает состояние поставки указанного магазина либо ответ склада, что она ещё не принята. */
    @GetMapping("/stores/{storeId}/deliveries/{deliveryId}")
    public ResponseEntity<byte[]> status(@PathVariable String storeId, @PathVariable String deliveryId,
                                         @AuthenticationPrincipal Jwt jwt) {
        return gateway.status(storeId, deliveryId, jwt.getTokenValue());
    }
}
