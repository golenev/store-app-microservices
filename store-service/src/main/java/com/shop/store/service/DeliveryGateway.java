package com.shop.store.service;

import com.shop.store.codec.ShopCodec;
import com.shop.store.exception.ShopException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.net.http.HttpClient;
import java.time.Duration;

/** Передаёт только два запроса формы в WAREHOUSE. Не хранит поставки, не публикует события и не открывает транзакций. */
@Service
public class DeliveryGateway {
    private final RestClient warehouse;
    private final ShopCodec codec;

    /** Закрепляет адрес склада в настройках сервера. Не следует перенаправлениям с токеном администратора. */
    public DeliveryGateway(@Value("${WAREHOUSE_BASE_URL:http://localhost:6791}") String address, ShopCodec codec) {
        var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2))
                .followRedirects(HttpClient.Redirect.NEVER).build();
        var factory = new JdkClientHttpRequestFactory(client);
        factory.setReadTimeout(Duration.ofSeconds(10));
        warehouse = RestClient.builder().baseUrl(address).requestFactory(factory).build();
        this.codec = codec;
    }

    /** Передаёт неизменённое событие и JWT. При потере ответа клиент может повторить те же байты и идентификаторы. */
    public ResponseEntity<byte[]> publish(byte[] event, String token) {
        return forward(warehouse.post().uri("/technical/deliveries").contentType(MediaType.APPLICATION_JSON).body(event), token);
    }

    /** Проверяет оба идентификатора до подстановки в путь и запрашивает состояние одной поставки. */
    public ResponseEntity<byte[]> status(String store, String delivery, String token) {
        return forward(warehouse.get().uri("/stores/{store}/deliveries/{delivery}",
                codec.identifier(store), codec.identifier(delivery)), token);
    }

    /** Передаёт только Bearer, статус и JSON. Сетевой сбой или неожиданный ответ не доказывают отмену публикации. */
    private ResponseEntity<byte[]> forward(RestClient.RequestHeadersSpec<?> request, String token) {
        try {
            return request.headers(headers -> headers.setBearerAuth(token)).exchange((outgoing, response) -> {
                var status = response.getStatusCode();
                var type = response.getHeaders().getContentType();
                if ((!status.is2xxSuccessful() && !status.is4xxClientError())
                        || type == null || !MediaType.APPLICATION_JSON.isCompatibleWith(type)) throw unavailable();
                return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON).body(response.getBody().readAllBytes());
            });
        } catch (RestClientException failure) {
            throw unavailable();
        }
    }

    /** Скрывает детали соединения и сообщает форме, что результат операции пока неизвестен. */
    private ShopException unavailable() {
        return new ShopException(503, "DEPENDENCY_UNAVAILABLE", "Не удалось получить ответ склада");
    }
}
