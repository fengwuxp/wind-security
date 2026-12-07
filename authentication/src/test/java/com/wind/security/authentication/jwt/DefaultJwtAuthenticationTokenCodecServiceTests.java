package com.wind.security.authentication.jwt;

import com.nimbusds.jwt.SignedJWT;
import com.wind.common.WindHttpConstants;
import com.wind.common.enums.WindClientDeviceType;
import com.wind.common.exception.BaseException;
import com.wind.security.authentication.AuthenticationTokenCodecService;
import com.wind.security.authentication.AuthenticationTokenUserMapFactory;
import com.wind.security.authentication.WindAuthenticationToken;
import com.wind.security.authentication.WindAuthenticationUser;
import com.wind.security.authentication.CaffeineAuthenticationTokenUserMapFactory;
import com.wind.security.jwt.JwtTokenCodec;
import com.wind.trace.WindTraceContext;
import com.wind.trace.WindTracer;
import org.apache.commons.codec.digest.DigestUtils;
import org.apache.commons.lang3.RandomStringUtils;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.text.ParseException;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

/**
 * @author wuxp
 * @date 2025-05-20 15:15
 **/
class DefaultJwtAuthenticationTokenCodecServiceTests {

    private final AuthenticationTokenUserMapFactory factory = createFactory();

    private final JwtProperties jwtProperties = JwtTokenCodecTests.jwtProperties(Duration.ofHours(1));

    private final AuthenticationTokenCodecService tokenCodecService = createCodeService(factory);

    @Test
    void testUnboundAccessTokenRemainsUsableWithTracedDevice() throws ParseException {
        WindAuthenticationToken token = tokenCodecService.generateToken(new WindAuthenticationUser(1L, RandomStringUtils.secure().nextAlphabetic(12)));
        Assertions.assertFalse(SignedJWT.parse(token.tokenValue()).getJWTClaimsSet().getClaims().containsKey("device_fp"));
        WindAuthenticationToken parsed = WindTracer.TRACER.callWithContext(trace("test-device-001", "192.0.2.1"),
                () -> tokenCodecService.parseAndValidateToken(token.tokenValue()));
        Assertions.assertEquals(token.id(), parsed.id());
        Assertions.assertEquals(token.subject(), parsed.subject());
    }

    @Test
    void testGenerateTokenWithBearer() {
        WindAuthenticationToken token = tokenCodecService.generateToken(new WindAuthenticationUser(1L, RandomStringUtils.secure().nextAlphabetic(12)));
        WindAuthenticationToken parsed = tokenCodecService.parseAndValidateToken(WindHttpConstants.API_TOKEN_BEARER_PREFIX + token.tokenValue());
        Assertions.assertEquals(token.id(), parsed.id());
        Assertions.assertEquals(token.subject(), parsed.subject());
    }

    @Test
    void testParseAndValidateTokenWithException() {
        WindAuthenticationToken token = tokenCodecService.generateToken(new WindAuthenticationUser(1L, RandomStringUtils.secure().nextAlphabetic(12)));
        factory.userToken(WindClientDeviceType.UNKNOWN).remove(token.subject());
        String accessToken = token.tokenValue();
        BaseException exception = Assertions.assertThrows(BaseException.class, () -> tokenCodecService.parseAndValidateToken(accessToken));
        Assertions.assertEquals("invalid access token user", exception.getMessage());
    }

    @Test
    void testGenerateRefreshToken() {
        WindAuthenticationToken token = tokenCodecService.generateRefreshToken("1");
        WindAuthenticationToken parsed = tokenCodecService.parseAndValidateRefreshToken(token.tokenValue());
        Assertions.assertEquals(token.id(), parsed.id());
        Assertions.assertEquals(token.subject(), parsed.subject());
    }

    @Test
    void testParseAndValidateRefreshTokenWithException() {
        WindAuthenticationToken token = tokenCodecService.generateRefreshToken("1");
        tokenCodecService.revokeAllToken(token.subject());
        String refreshToken = token.tokenValue();
        BaseException exception = Assertions.assertThrows(BaseException.class, () -> tokenCodecService.parseAndValidateRefreshToken(refreshToken));
        Assertions.assertEquals("invalid refresh token user", exception.getMessage());
    }

    @Test
    void testBoundRefreshTokenAcrossRequestsAndServiceInstances() throws ParseException {
        String deviceId = "test-device-001";
        WindAuthenticationToken token = WindTracer.TRACER.callWithContext(trace(deviceId, "192.0.2.1"), () -> tokenCodecService.generateRefreshToken("1"));
        SignedJWT jwt = SignedJWT.parse(token.tokenValue());
        String fingerprint = jwt.getJWTClaimsSet().getStringClaim("device_fp");
        Assertions.assertEquals(DigestUtils.sha256Hex(deviceId), fingerprint);
        Assertions.assertFalse(jwt.getPayload().toString().contains(deviceId));

        AuthenticationTokenCodecService secondService = createCodeService(factory);
        WindTracer.TRACER.runWithContext(trace(deviceId, "192.0.2.2"), () -> {
            Assertions.assertEquals(token.id(), secondService.parseAndValidateRefreshToken(token.tokenValue()).id());
            secondService.revokeAllToken(token.subject());
            Assertions.assertThrows(BaseException.class, () -> tokenCodecService.parseAndValidateRefreshToken(token.tokenValue()));
        });
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"test-device-002", " "})
    void testBoundRefreshTokenRequiresOriginalDevice(String presentedDeviceId) {
        WindAuthenticationToken token = WindTracer.TRACER.callWithContext(trace("test-device-001", "192.0.2.1"), () -> tokenCodecService.generateRefreshToken("1"));
        WindTracer.TRACER.runWithContext(trace(presentedDeviceId, "192.0.2.1"),
                () -> Assertions.assertThrows(BaseException.class, () -> tokenCodecService.parseAndValidateRefreshToken(token.tokenValue())));
    }

    @Test
    void testBoundRefreshTokenWithoutTraceIsRejected() {
        WindAuthenticationToken token = WindTracer.TRACER.callWithContext(trace("test-device-001", "192.0.2.1"), () -> tokenCodecService.generateRefreshToken("1"));
        BaseException exception = Assertions.assertThrows(BaseException.class, () -> tokenCodecService.parseAndValidateRefreshToken(token.tokenValue()));
        Assertions.assertEquals("invalid token", exception.getMessage());
    }

    @Test
    void testUnboundRefreshTokenRemainsUsableWithTracedDevice() throws ParseException {
        WindAuthenticationToken token = WindTracer.TRACER.callWithContext(trace(null, "192.0.2.1"), () -> tokenCodecService.generateRefreshToken("1"));
        Assertions.assertFalse(SignedJWT.parse(token.tokenValue()).getJWTClaimsSet().getClaims().containsKey("device_fp"));
        WindTracer.TRACER.runWithContext(trace("test-device-001", "192.0.2.2"),
                () -> Assertions.assertEquals(token.id(), tokenCodecService.parseAndValidateRefreshToken(token.tokenValue()).id()));
    }

    @Test
    void testBoundAccessTokenRequiresOriginalDevice() throws ParseException {
        String deviceId = "test-device-001";
        WindAuthenticationToken token = WindTracer.TRACER.callWithContext(trace(deviceId, "192.0.2.1"),
                () -> tokenCodecService.generateToken(new WindAuthenticationUser(1L, "test-user")));
        Assertions.assertEquals(DigestUtils.sha256Hex(deviceId), SignedJWT.parse(token.tokenValue()).getJWTClaimsSet().getStringClaim("device_fp"));
        WindTracer.TRACER.runWithContext(trace(deviceId, "192.0.2.2"),
                () -> Assertions.assertEquals(token.id(), tokenCodecService.parseAndValidateToken(token.tokenValue()).id()));
        WindTracer.TRACER.runWithContext(trace("test-device-002", "192.0.2.1"),
                () -> Assertions.assertThrows(BaseException.class, () -> tokenCodecService.parseAndValidateToken(token.tokenValue())));
        Assertions.assertThrows(BaseException.class, () -> tokenCodecService.parseAndValidateToken(token.tokenValue()));
    }

    private WindTraceContext trace(@Nullable String deviceId, String remoteAddress) {
        Map<String, Object> variables = new HashMap<>();
        variables.put(WindHttpConstants.HTTP_REQUEST_IP_ATTRIBUTE_NAME, remoteAddress);
        if (deviceId != null) {
            variables.put(WindHttpConstants.HTTP_REQUEST_CLIENT_ID_HEADER_NAME, deviceId);
        }
        return WindTraceContext.withTrace(null, variables);
    }

    private AuthenticationTokenCodecService createCodeService(AuthenticationTokenUserMapFactory factory) {
        JwtTokenCodec tokenCodec = JwtTokenCodecTests.createCodec(jwtProperties);
        return new DefaultJwtAuthenticationTokenCodecService(tokenCodec, factory);
    }

    private AuthenticationTokenUserMapFactory createFactory() {
        return new CaffeineAuthenticationTokenUserMapFactory(new JwtProperties());
    }
}
