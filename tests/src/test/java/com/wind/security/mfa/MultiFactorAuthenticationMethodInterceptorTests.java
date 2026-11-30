package com.wind.security.mfa;

import com.wind.common.WindConstants;
import com.wind.common.exception.BaseException;
import com.wind.security.mfa.aop.MultiFactorAuthentication;
import com.wind.security.mfa.aop.MultiFactorAuthenticationMethodInterceptor;
import com.wind.security.mfa.request.MultiFactorAuthenticationOwnerKey;
import com.wind.security.mfa.request.MultiFactorAuthenticationRequest;
import com.wind.trace.WindTracer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.aop.support.DefaultPointcutAdvisor;
import org.springframework.aop.support.annotation.AnnotationMatchingPointcut;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.Duration;
import java.util.HashSet;
import java.util.Set;

import static com.wind.common.WindHttpConstants.HTTP_REQUEST_CLIENT_ID_HEADER_NAME;
import static com.wind.common.WindHttpConstants.HTTP_REQUEST_IP_ATTRIBUTE_NAME;
import static com.wind.security.mfa.MfaConstants.MFA_CODE_HEADER_NAME;
import static com.wind.security.mfa.MfaConstants.MFA_TYPE_HEADER_NAME;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 通过与指南一致的 Advisor 和真实 Spring 代理，验证敏感方法的 MFA 保护及成功执行。
 */
class MultiFactorAuthenticationMethodInterceptorTests {

    private static final String SCENE = "CHANGE_EMAIL";

    private static final String NEW_EMAIL = "updated@example.com";

    private static final MultiFactorAuthenticationOwnerKey OWNER = new MultiFactorAuthenticationOwnerKey("user-1", SCENE, null, "device-1");

    private final MockHttpServletRequest request = new MockHttpServletRequest("POST", "/account/change-email");

    private final StoredAuthenticationStates states = new StoredAuthenticationStates();

    private String previousApplicationName;

    @BeforeEach
    void setUp() {
        previousApplicationName = System.getProperty(WindConstants.SPRING_APPLICATION_NAME);
        System.setProperty(WindConstants.SPRING_APPLICATION_NAME, "mfa-proxy-tests");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
        if (previousApplicationName == null) {
            System.clearProperty(WindConstants.SPRING_APPLICATION_NAME);
        } else {
            System.setProperty(WindConstants.SPRING_APPLICATION_NAME, previousApplicationName);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void testImplementationAnnotationRejectsMissingFactor(boolean classProxy) {
        ImplementationAnnotatedAccount target = new ImplementationAnnotatedAccount();
        AccountOperations account = proxy(AccountOperations.class, target, classProxy);

        assertFactorRejected(account::changeEmail, target);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void testInterfaceAnnotationRejectsMissingFactor(boolean classProxy) {
        InterfaceAnnotatedAccount target = new InterfaceAnnotatedAccount();
        AnnotatedAccountOperations account = proxy(AnnotatedAccountOperations.class, target, classProxy);

        assertFactorRejected(account::changeEmail, target);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void testGenericImplementationAnnotationRejectsMissingFactor(boolean classProxy) {
        GenericAccount target = new GenericAccount();
        GenericAccountOperations<?> account = proxy(GenericAccountOperations.class, target, classProxy);

        assertFactorRejected(account::changeEmail, target);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void testImplementationAnnotationAcceptsValidFactor(boolean classProxy) {
        ImplementationAnnotatedAccount target = new ImplementationAnnotatedAccount();
        AccountOperations account = proxy(AccountOperations.class, target, classProxy);

        assertValidFactor(account::changeEmail, target);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void testInterfaceAnnotationAcceptsValidFactor(boolean classProxy) {
        InterfaceAnnotatedAccount target = new InterfaceAnnotatedAccount();
        AnnotatedAccountOperations account = proxy(AnnotatedAccountOperations.class, target, classProxy);

        assertValidFactor(account::changeEmail, target);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void testGenericImplementationAnnotationAcceptsValidFactor(boolean classProxy) {
        GenericAccount target = new GenericAccount();
        GenericAccountOperations<?> account = proxy(GenericAccountOperations.class, target, classProxy);

        assertValidFactor(account::changeEmail, target);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void testImplementationAnnotationRejectsInvalidFactor(boolean classProxy) {
        ImplementationAnnotatedAccount target = new ImplementationAnnotatedAccount();
        AccountOperations account = proxy(AccountOperations.class, target, classProxy);
        request.addHeader(MFA_TYPE_HEADER_NAME, MultiFactorAuthenticationType.TOTP.name());
        request.addHeader(MFA_CODE_HEADER_NAME, "invalid-code");

        assertFactorRejected(account::changeEmail, target);
    }

    private void assertFactorRejected(Runnable action, AccountState target) {
        inRequest(() -> assertThrows(BaseException.class, action::run));
        assertEquals("original@example.com", target.email);
        assertFalse(states.isAuthenticated(OWNER));
    }

    private void assertValidFactor(Runnable action, AccountState target) {
        request.addHeader(MFA_TYPE_HEADER_NAME, MultiFactorAuthenticationType.TOTP.name());
        request.addHeader(MFA_CODE_HEADER_NAME, "123456");

        inRequest(action);

        assertEquals(NEW_EMAIL, target.email);
        assertTrue(states.isAuthenticated(OWNER));
    }

    private <T> T proxy(Class<T> contract, Object target, boolean classProxy) {
        MultiFactorAuthenticator authenticator = new MultiFactorAuthenticator() {
            @Override
            public boolean verify(MultiFactorAuthenticationRequest authentication) {
                return OWNER.userId().equals(authentication.userId())
                        && SCENE.equals(authentication.scene())
                        && authentication.mfaType() == MultiFactorAuthenticationType.TOTP
                        && "123456".equals(authentication.code());
            }

            @Override
            public boolean supports(MultiFactorAuthenticationType type) {
                return type == MultiFactorAuthenticationType.TOTP;
            }
        };
        MultiFactorAuthenticationMethodInterceptor interceptor = new MultiFactorAuthenticationMethodInterceptor(authenticator, states, OWNER::userId);
        ProxyFactory factory = new ProxyFactory(target);
        factory.setProxyTargetClass(classProxy);
        factory.addAdvisor(new DefaultPointcutAdvisor(
                new AnnotationMatchingPointcut(null, MultiFactorAuthentication.class, true), interceptor));
        return contract.cast(factory.getProxy());
    }

    private void inRequest(Runnable action) {
        WindTracer.TRACER.run(() -> {
            WindTracer.TRACER.putVariable(HTTP_REQUEST_CLIENT_ID_HEADER_NAME, OWNER.deviceId());
            WindTracer.TRACER.putVariable(HTTP_REQUEST_IP_ATTRIBUTE_NAME, "127.0.0.1");
            action.run();
        });
    }

    public interface AccountOperations {

        String changeEmail();
    }

    public interface AnnotatedAccountOperations {

        @MultiFactorAuthentication(SCENE)
        String changeEmail();
    }

    public interface GenericAccountOperations<T> {

        T changeEmail();
    }

    public abstract static class AccountState {

        String email = "original@example.com";
    }

    public static class ImplementationAnnotatedAccount extends AccountState implements AccountOperations {

        @Override
        @MultiFactorAuthentication(SCENE)
        public String changeEmail() {
            email = NEW_EMAIL;
            return email;
        }
    }

    public static class InterfaceAnnotatedAccount extends AccountState implements AnnotatedAccountOperations {

        @Override
        public String changeEmail() {
            email = NEW_EMAIL;
            return email;
        }
    }

    public static class GenericAccount extends AccountState implements GenericAccountOperations<String> {

        @Override
        @MultiFactorAuthentication(SCENE)
        public String changeEmail() {
            email = NEW_EMAIL;
            return email;
        }
    }

    private static class StoredAuthenticationStates implements MultiFactorAuthenticationStateManager {

        private final Set<MultiFactorAuthenticationOwnerKey> authenticated = new HashSet<>();

        @Override
        public void authenticate(MultiFactorAuthenticationOwnerKey ownerKey, Duration ttl) {
            authenticated.add(ownerKey);
        }

        @Override
        public void unAuthenticate(MultiFactorAuthenticationOwnerKey ownerKey) {
            authenticated.remove(ownerKey);
        }

        @Override
        public boolean isAuthenticated(MultiFactorAuthenticationOwnerKey ownerKey) {
            return authenticated.contains(ownerKey);
        }
    }
}
