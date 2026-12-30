package com.shop.security;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;

import java.time.Instant;
import java.util.Base64;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Проверяет границы доверия трёх сервисов без внешнего окружения. */
@Tag("unit")
class ShopJwtTest {
    private final byte[] key = new byte[32];
    private final ShopJwt tokens = new ShopJwt(Base64.getEncoder().encodeToString(key));

    /** Сверяет роль и срок токена администратора после проверки подписи, не полагаясь на декодирование строки в браузере. */
    @Test
    void adminGetsFifteenMinutes() {
        var jwt = tokens.decoder().decode(tokens.admin("admin"));
        assertThat(jwt.getSubject()).isEqualTo("admin");
        assertThat(jwt.getClaimAsStringList("roles")).containsExactly("ADMIN");
        assertThat(jwt.getExpiresAt()).isEqualTo(jwt.getIssuedAt().plusSeconds(900));
    }

    /** Даже при правильной подписи отклоняет просроченный JWT, токен для другого получателя и неверного издателя. */
    @Test
    void rejectsTokensOutsideShopContract() {
        Instant future = Instant.now().plusSeconds(60);
        assertThatThrownBy(() -> tokens.decoder().decode(signed("urn:shop", "shop-api", Instant.now().minusSeconds(10))))
                .isInstanceOf(JwtException.class);
        assertThatThrownBy(() -> tokens.decoder().decode(signed("urn:shop", "another-api", future)))
                .isInstanceOf(JwtException.class);
        assertThatThrownBy(() -> tokens.decoder().decode(signed("urn:other", "shop-api", future)))
                .isInstanceOf(JwtException.class);
        assertThatThrownBy(() -> tokens.decoder().decode(signed("urn:shop", "shop-api", null)))
                .isInstanceOf(JwtException.class);
    }

    /** При разных ключах два экземпляра сервисов не должны принимать токены друг друга. */
    @Test
    void rejectsForeignSignature() {
        byte[] distinct = new byte[32];
        distinct[0] = 1;
        var issuer = new ShopJwt(Base64.getEncoder().encodeToString(distinct));
        assertThatThrownBy(() -> tokens.decoder().decode(issuer.admin("admin"))).isInstanceOf(JwtException.class);
    }

    /** Формирует подписанную тестовую запись с указанными границами доступа без ожидания истечения времени. */
    private String signed(String issuer, String audience, Instant expires) {
        var claims = JwtClaimsSet.builder().issuer(issuer).audience(List.of(audience))
                .subject("admin").issuedAt(Instant.now().minusSeconds(60));
        if (expires != null) claims.expiresAt(expires);
        var encoder = new NimbusJwtEncoder(new ImmutableSecret<>(key));
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(),
                claims.build())).getTokenValue();
    }
}
