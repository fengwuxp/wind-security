# 在 Servlet 应用中使用 JWT 和请求授权

[密钥配置](#安装与配置) · [状态存储](#注册令牌状态存储) · [签发与退出](#签发校验与退出) · [设备绑定](#设备分区与设备绑定) · [HTTP 授权](#将-http-请求接入功能权限判断) · [令牌刷新](#访问令牌过期后如何刷新)

## 一次登录如何成为后续请求的身份

1. 登录凭证用于证明调用者是谁。应用的认证提供者校验凭证，将账号解析为稳定的主体 ID，并构造 `WindAuthenticationUser`。
2. 应用为主体签发访问令牌及刷新令牌。访问令牌用于后续业务请求，刷新令牌供续期入口识别主体。服务端分别登记当前有效的令牌 ID。
3. 收到业务请求时，过滤器或 `SecurityContextRepository` 校验 JWT 和服务端映射，恢复该次请求的身份，并装入当前有效的角色或权限。Spring Security 随后执行登录条件和功能授权。
4. 刷新或退出改变令牌的有效状态。应用在刷新时重新核实用户并签发令牌，在退出时撤销相应分区的服务端映射。角色变更和具体对象能否访问，由本次授权判断确定。

## 安装与配置

Spring Boot 应用引入 `com.wind.security:wind-security-authentication:4.1.0-SNAPSHOT` 与 `org.springframework.boot:spring-boot-starter-security`。若已导入 `com.wind.security:wind-security-dependencies` BOM，前者的版本由 BOM 管理，后者沿用应用的 Spring Boot 依赖管理。应用直接使用底层 JWT 编解码器时，可单独依赖 `com.wind.security:wind-security-jwt`。

以下配置使用 RSA 签发 JWT，关闭独立的登录请求参数加密功能。把公钥的 X.509 SubjectPublicKeyInfo DER、私钥的 PKCS#8 DER 分别编码为单行 Base64，从部署环境注入。保留 PEM 的首尾标记或原样粘贴多行文本都会导致密钥解析失败。

```yaml
wind:
  security:
    jwt:
      issuer: order-service
      audience: order-api
      rsa-public-key: ${WIND_JWT_PUBLIC_KEY}
      rsa-private-key: ${WIND_JWT_PRIVATE_KEY}
      effective-time: 2h
      refresh-effective-time: 3d
    authentication:
      crypto:
        enabled: false
```

| 属性 | 默认值 | 生效位置 |
| --- | --- | --- |
| `wind.security.enabled` | `true` | 启用 authentication 模块自动装配 |
| `wind.security.jwt.enabled` | `true` | 创建 JWT 配置与 RS256 编解码器 |
| `wind.security.jwt.issuer`、`audience` | 未设置 | 签发时写入对应声明。需要按颁发方、接收方隔离的消费端，应显式配置对应的声明校验 |
| `wind.security.jwt.effective-time`、`refresh-effective-time` | `2h`、`3d` | 签发访问、刷新令牌的默认时长，也是内置 Caffeine 工厂的分区缓存写入后存活时间 |
| `wind.security.jwt.allow-multi-device-per-type` | `false` | 内置 Caffeine 工厂默认共用一个设备分区。设为 `true` 后，每种设备类型各保留一份映射 |
| `wind.security.jwt.header-name` | `Authorization` | 提供给宿主读取的配置。下文过滤器直接读取 `HttpHeaders.AUTHORIZATION`，改名时要同步修改过滤器和客户端 |
| `wind.security.authentication.crypto.enabled` | `true` | 使用请求参数加密时，在同一前缀下提供 `rsa-public-key` 和 `rsa-private-key`。参数加密器在应用启动事件中加载这组密钥 |

## 注册令牌状态存储

启动时已有 `JwtTokenCodec` 和 `AuthenticationTokenUserMapFactory` 两个 Bean，自动配置才会创建 `AuthenticationTokenCodecService`。单实例应用可以在自己的配置类中注册 Caffeine 工厂。

```java
import com.wind.security.authentication.AuthenticationTokenUserMapFactory;
import com.wind.security.authentication.CaffeineAuthenticationTokenUserMapFactory;
import com.wind.security.authentication.jwt.JwtProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class TokenStorageConfiguration {
    @Bean
    AuthenticationTokenUserMapFactory authenticationTokenUserMapFactory(JwtProperties jwt) {
        return new CaffeineAuthenticationTokenUserMapFactory(jwt);
    }
}
```

该工厂分别维护访问令牌、刷新令牌的“用户键 → 当前令牌 ID”映射，并保存在进程内。相同用户键、相同分区再次签发同类令牌时，旧令牌 ID 会被替换。多个实例需要相同的签发、验证和撤销结果时，由宿主实现工厂接口并共享映射。若调用方在签发时传入单次 TTL，令牌中的到期时间会改变，内置映射的缓存期限仍取配置值。

## 签发、校验与退出

下面的登录方法接收已经通过凭证校验的主体。访问令牌可从 `Authorization: Bearer <token>` 中解析，刷新入口则将刷新令牌的原始字符串传给 `parseAndValidateRefreshToken`。后者返回主体标识，宿主按此标识重新读取有效用户与权限，并按应用的会话策略签发新令牌。

```java
import com.wind.security.authentication.AuthenticationTokenCodecService;
import com.wind.security.authentication.WindAuthenticationToken;
import com.wind.security.authentication.WindAuthenticationUser;

record SessionTokens(String accessToken, String refreshToken) {}

class Sessions {
    private final AuthenticationTokenCodecService tokens;

    Sessions(AuthenticationTokenCodecService tokens) {
        this.tokens = tokens;
    }

    SessionTokens issueAfterLogin(WindAuthenticationUser authenticatedUser) {
        WindAuthenticationToken access = tokens.generateToken(authenticatedUser);
        WindAuthenticationToken refresh = tokens.generateRefreshToken(authenticatedUser.id());
        return new SessionTokens(access.tokenValue(), refresh.tokenValue());
    }

    WindAuthenticationUser readPrincipal(String authorizationHeader) {
        return tokens.parseAndValidateToken(authorizationHeader).requireUser();
    }

    String readRefreshSubject(String rawRefreshToken) {
        return tokens.parseAndValidateRefreshToken(rawRefreshToken).subject();
    }

    void signOut(String authenticatedUserId) {
        tokens.revokeAllToken(authenticatedUserId);
    }
}
```

解析时同时检查 JWT 与存储中的令牌 ID。签名无效、过期或映射缺失时，宿主终止认证。请求身份恢复成功后，再用可信来源读取的角色或权限构造已认证的 Spring `Authentication`。模块提供的 `JwtAuthenticationToken` 三参构造器接受权限集合，二参构造器表示尚未完成认证。访问令牌中的用户属性对持有者可读，签发时仅写入可以交给客户端的字段。

### 设备分区与设备绑定

启用按设备类型分区时，`Wind-Device-Type` 决定使用哪个分区。缺省时由请求解析器推断，离开 HTTP 请求时为 `UNKNOWN`。允许值为 `UNKNOWN`、`ANDROID_PHONE`、`ANDROID_PAD`、`IPHONE`、`IPAD`、`WINDOWS`、`MAC`、`LINUX`，区分大小写。登录、刷新和退出入口也应校验该请求头。

默认用户键取 JWT 的 `subject`。自定义 `AuthenticationTokenKeyGenerator` 时要保证签发与验证采用相同的键，退出时的 `applyContext(userId)` 也要能定位该键。刷新令牌的用户键应从主体标识取得，解析结果的 `user()` 为空。

`JwtTokenCodec` 从当前 `WindTracer` 上下文读取 `Wind-Device-Id`。HTTP 入口按 [TraceFilter 接线说明](captcha-and-mfa.md#将设备标识带入-mfa-请求)注册过滤器，确保它在签发或解析令牌前将设备标识写入上下文。WebSocket 等非 HTTP 入口如需校验已绑定设备的令牌，应在解析前将握手携带的设备标识绑定到同名 trace 变量。签发访问令牌和刷新令牌时，如果设备标识非空白，就将其 SHA-256 十六进制摘要写入 `device_fp`。解析带有该声明的令牌时，当前设备标识缺失或摘要不匹配均会拒绝认证。同一设备换 IP 可以正常使用。

旧令牌以及签发时未提供设备标识的令牌沿用原有校验。多实例滚动升级时，所有校验令牌的节点升级后才会统一执行设备校验。

`revokeAllToken` 在**当前设备分区和当前用户键**上移除两类映射。退出路径会忽略访问令牌映射的删除异常，再尝试删除刷新令牌映射。跨设备退出和多实例撤销需要由宿主的状态存储提供相应保证。底层 `JwtTokenCodec.parse` 校验 JWT 签名、有效期和已绑定的设备标识。依赖服务端会话撤销的入口应使用上例的状态校验服务。

## 将 HTTP 请求接入功能权限判断

宿主可实现 `WebRequestAuthorityLoader.load(request)`，按 HTTP 方法和路径返回该请求所需的权限标识。检测到这个 Bean 时，自动配置创建 `WebRequestAuthorizationManager`。对已认证请求，管理器先检查 `isSuperAdmin()`。命中即通过本次路由的功能检查，其余请求按加载到的权限执行 `hasAnyAuthority`。具体业务对象仍须通过 DATA 判断。默认角色服务使用 `ROLE_` 前缀，超级管理员对应 `ROLE_SUPER_ADMIN`。应用需要其他前缀时，可提供自己的 `WindSecurityAccessOperations` Bean。

`WebRequestAuthorizationManager` 的输入约定中，空权限集合表示公开访问，空认证或尚未认证也返回允许。为受保护接口配置独立的登录条件，加载权限失败时传递错误。下面的配置要求加载器为每个受保护路由返回已登记的非空权限集合。

应用实现下例的 `CurrentAuthorities` Bean，按 `user.id()` 复核账号当前可用性，从本次可信作用域装载有效权限，权限源故障向上传递。过滤器只注册在无状态的 Spring Security 链内，位于 `SecurityContextHolderFilter` 之后、`AnonymousAuthenticationFilter` 和 `AuthorizationFilter` 之前。请求结束时由外层上下文过滤器清理线程上的认证。示例采用上文的 Caffeine 状态工厂；若自定义令牌存储也以 `BaseException` 报告基础设施错误，须在接入处区分故障与无效凭证，再决定 HTTP 响应。

下面的过滤链用于客户端显式提交凭证的 API。业务请求使用 `Authorization: Bearer ...`，刷新请求单独提交刷新令牌，凭证不从 Cookie、表单登录或 HTTP Basic 取得。示例因此关闭 CSRF，并采用无状态会话。若应用使用浏览器自动携带的 Cookie 或其他凭证，应保留 CSRF 防护。写请求需要按应用采用的 CSRF 仓库取得并携带 Token，不能仅因使用无状态会话就关闭 CSRF。

```java
import com.wind.common.enums.WindClientDeviceType;
import com.wind.common.exception.BaseException;
import com.wind.security.authentication.AuthenticationTokenCodecService;
import com.wind.security.authentication.WindAuthenticationUser;
import com.wind.security.authority.WebRequestAuthorizationManager;
import com.wind.security.web.context.JwtAuthenticationToken;
import com.wind.web.util.HttpServletRequestUtils;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Collection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authorization.AuthenticatedAuthorizationManager;
import org.springframework.security.authorization.AuthorizationManagers;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import org.springframework.web.filter.OncePerRequestFilter;

@Configuration(proxyBeanMethods = false)
class ApiAuthorizationConfiguration {
    interface CurrentAuthorities {
        Collection<? extends GrantedAuthority> load(WindAuthenticationUser user);
    }

    @Bean
    SecurityFilterChain api(HttpSecurity http, AuthenticationTokenCodecService tokens,
                            CurrentAuthorities authorities, WebRequestAuthorizationManager requestPermissions)
            throws Exception {
        var bearer = new OncePerRequestFilter() {
            @Override
            protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                            FilterChain chain) throws IOException, ServletException {
                String deviceType = HttpServletRequestUtils.getHeader("Wind-Device-Type", request);
                if (deviceType != null && !deviceType.isBlank()) {
                    try {
                        WindClientDeviceType.valueOf(deviceType);
                    } catch (IllegalArgumentException invalidDeviceType) {
                        response.setStatus(400);
                        return;
                    }
                }
                String header = request.getHeader(HttpHeaders.AUTHORIZATION);
                if (header != null) {
                    if (!header.startsWith("Bearer ") || header.length() == 7) {
                        response.setStatus(401);
                        return;
                    }
                    WindAuthenticationUser user;
                    try {
                        user = tokens.parseAndValidateToken(header).requireUser();
                    } catch (JwtException | BaseException invalidToken) {
                        response.setStatus(401);
                        return;
                    }
                    var authentication = new JwtAuthenticationToken(user, null, authorities.load(user));
                    var context = SecurityContextHolder.createEmptyContext();
                    context.setAuthentication(authentication);
                    SecurityContextHolder.setContext(context);
                }
                chain.doFilter(request, response);
            }
        };
        http.csrf(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .addFilterBefore(bearer, AnonymousAuthenticationFilter.class)
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((request, response, failure) -> response.setStatus(401))
                        .accessDeniedHandler((request, response, failure) -> response.setStatus(403)))
                .authorizeHttpRequests(requests -> requests
                        .requestMatchers("/public/**").permitAll()
                        .requestMatchers("/api/**").access(AuthorizationManagers.allOf(
                                AuthenticatedAuthorizationManager.<RequestAuthorizationContext>authenticated(),
                                requestPermissions))
                        .anyRequest().denyAll());
        return http.build();
    }
}
```

此过滤器先校验设备类型，再校验令牌。非法设备类型返回 `400`，无效令牌返回 `401`。对已配置非空权限集合的 `/api/**` 路由，已登录的非超级管理员若不持有其中任何一项权限，授权链返回 `403`。登录和刷新路由也须经过请求头校验。其他协议入口在调用令牌服务前做相同检查。

应用可在 Spring 方法安全中用 `@PreAuthorize` 检查业务动作。具体数据的读写许可由宿主提供的 `WindDataAccessOperations` 判断。列表、总数和分页则在原业务查询施加范围，数据归属、有效授予与写事务由对应业务系统负责。[数据权限接口](../../core/src/main/java/com/wind/security/core/WindDataAccessOperations.java)

遇到 `invalid access token user` 时，检查签发和验证是否使用同一工厂、设备类型和用户键，映射是否已被撤销或过期。`invalid access token` 表示该键仍有记录，但保存的令牌 ID 与本次令牌不同。验证 HTTP 接入时，至少从应用入口分别请求公开路由、需要认证的路由和已登录但缺少对应功能的路由，核对实际登录失败、拒绝处理与业务返回值。

### 访问令牌过期后如何刷新

示例宿主为登录和刷新分别提供 `POST /public/login` 和 `POST /public/refresh`。`permitAll()` 允许没有访问令牌的请求到达这些入口，但不会跳过前面的 Bearer 过滤器。客户端不要为这两个请求自动附加 `Authorization`。只要带上过期的访问令牌，过滤器就会先返回 `401`，请求无法到达刷新方法。

以下请求沿用登录时的设备类型和标识。路径和请求体字段由宿主约定，刷新令牌使用登录响应中的原始字符串，不加 `Bearer` 前缀。

```http
POST /public/refresh HTTP/1.1
Content-Type: application/json
Wind-Device-Type: MAC
Wind-Device-Id: browser-installation-42

{"refreshToken":"<refresh-token>"}
```

1. 宿主调用上文的 `readRefreshSubject(refreshToken)`。`parseAndValidateRefreshToken` 校验 JWT、已绑定的设备标识和当前分区中的刷新令牌映射。令牌缺失、过期、撤销或校验失败时拒绝刷新，不签发新令牌。
2. 按返回的 `subject` 重新查询账号与有效权限，确认账号可用且主体一致后才按会话策略签发。不要从客户端提交的用户 ID 或权限恢复身份。
3. 客户端保存新访问令牌。若宿主同时换发刷新令牌，也要保存新值。用新访问令牌请求 `/api/**` 时，仍需通过登录和功能权限检查。

按[请求验证表](../getting-started/existing-service.md#验证请求结果)检查应用真实路由的匿名访问、功能缺权、刷新和退出撤销结果。
