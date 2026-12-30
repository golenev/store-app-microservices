package com.shop.security;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;

import javax.crypto.spec.SecretKeySpec;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

/** Выпускает и проверяет короткоживущие JWT внутри доверенной группы сервисов учебного магазина. */
public final class ShopJwt {
    public static final Duration ADMIN_LIFETIME = Duration.ofMinutes(15);
    private static final String ISSUER = "urn:shop";
    private static final String AUDIENCE = "shop-api";
    private final JwtEncoder encoder;
    private final NimbusJwtDecoder decoder;

    /** Принимает общий ключ в Base64. При отсутствии 256 бит ключевого материала останавливает запуск. */
    public ShopJwt(@Value("${SHOP_JWT_SECRET}") String encodedKey) {
        byte[] bytes = Base64.getDecoder().decode(encodedKey);
        if (bytes.length < 32) throw new IllegalArgumentException("Для SHOP_JWT_SECRET требуется не менее 32 байт");
        var key = new SecretKeySpec(bytes, "HmacSHA256");
        encoder = new NimbusJwtEncoder(new ImmutableSecret<>(key));
        decoder = NimbusJwtDecoder.withSecretKey(key).macAlgorithm(MacAlgorithm.HS256).build();
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                new JwtIssuerValidator(ISSUER), new JwtTimestampValidator(Duration.ZERO), ShopJwt::validateClaims));
    }

    /** Проверяет назначение, наличие срока и имени. Токен без обязательных полей не даёт доступа к API. */
    private static OAuth2TokenValidatorResult validateClaims(Jwt jwt) {
        if (jwt.getAudience() != null && jwt.getAudience().contains(AUDIENCE)
                && jwt.getExpiresAt() != null && jwt.getSubject() != null && !jwt.getSubject().isBlank()) {
            return OAuth2TokenValidatorResult.success();
        }
        return OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token"));
    }

    /** Возвращает проверку подписи, срока, издателя и получателя для фильтра Spring Security. */
    public JwtDecoder decoder() {
        return decoder;
    }

    /** Выдаёт JWT для прошедшего проверку администратора с указанным именем. */
    public String admin(String username) {
        return issue(username, "ADMIN", ADMIN_LIFETIME);
    }

    /** Выдаёт WAREHOUSE доступ только к расчёту тарифа. Войти с ним в магазин нельзя. */
    public String pricing() {
        return issue("warehouse-service", "PRICING", Duration.ofMinutes(1));
    }

    /** Подписывает имя, назначение и срок токена. У каждого выпуска собственный идентификатор. */
    private String issue(String subject, String role, Duration lifetime) {
        Instant now = Instant.now();
        var claims = JwtClaimsSet.builder().issuer(ISSUER).audience(List.of(AUDIENCE))
                .subject(subject).issuedAt(now).expiresAt(now.plus(lifetime)).id(UUID.randomUUID().toString())
                .claim("roles", List.of(role)).build();
        var header = JwsHeader.with(MacAlgorithm.HS256).type("JWT").build();
        return encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
    }
}
