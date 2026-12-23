# 接入验证码与多因子认证

邮箱注册、图片校验等场景使用 `com.wind.security:wind-security-captcha`。已登录用户为某项敏感操作再次证明身份时，使用 `com.wind.security:wind-security-mfa`。两个模块可独立引入。项目已导入 Wind Security BOM 时，各模块依赖可省略版本号。

## 选择验证码类型

一条验证码关联接收方或会话标识 `owner`、使用场景 `useScene` 和类型 `type`。生成器决定答案、展示内容、有效期与校验次数，管理器用这三项标识保存状态，生成与校验时都会去掉 `owner` 首尾空格并转为小写。邮件和短信由发送器投递，图片和二维码由应用展示。用户提交答案时，管理器按原标识校验并消费；使用验证码作 MFA 因子时，应用还需把验证结果绑定到本次已认证用户和敏感操作。

| 类型 | 生成与交付 | 默认有效期 / 可尝试次数 |
| --- | --- | --- |
| 邮箱 `EMAIL` | 内置生成器产生 6 位数字，应用注册邮件发送器，将 `captcha.value()` 投递到邮箱 | 10 分钟 / 3 次 |
| 手机短信 | 内置生成器和流控使用 `SMS`，应用注册支持该类型的短信发送器 | 内置生成器为 6 位数字，10 分钟 / 3 次 |
| 图形 `PICTURE` | 内置生成器产生 4 个字符。应用将 `generate(...).content()` 交给前端展示，服务端保留答案 | 3 分钟 / 1 次，默认 160 × 50 PNG |
| 二维码 `QR_CODE` | 应用注册 `QrCodeCaptchaContentGenerator`，复用已绑定的 `QrCodeCaptchaProperties` 并提供 `Supplier<String>`。生成器把该值编码为 Base64 图片，扫码确认流程由应用实现 | 3 分钟 / 15 次 |

图片和二维码的 `content()` 都是裸 Base64，默认 PNG 可加上 `data:image/png;base64,` 前缀展示；自定义图片格式时使用对应 MIME。展示接口返回图片内容和必要的会话标识，图形验证码的答案 `value()` 留在服务端，不直接序列化整个 `Captcha`。

二维码自动配置只提供属性 Bean，不创建生成器。应用将 `new QrCodeCaptchaContentGenerator(valueSupplier, properties)` 注册为 Bean，`properties` 复用自动绑定的配置，`valueSupplier` 提供本次二维码的值。这个值同时是校验答案与二维码载荷；仅让客户端回传扫码内容不能证明用户身份，扫码后的认证与确认由应用处理。

从 `SimpleCaptchaType.MOBILE_PHONE` 升级时，将发送器、校验入口和自定义缓存配置中的类型统一改为 `SMS`。默认存储按类型名区分验证码和发送计数。切换后，使用旧标识签发的在途验证码需要重新获取，短信发送计数从新缓存开始累计。

## 发送并验证邮箱验证码

Spring Boot 载入验证码模块后默认启用 `CaptchaAutoConfiguration`。它提供邮箱、手机和图片的内容生成器，并在有生成器和存储时提供 `CaptchaManager`。应用注册一个 `CaptchaSender` 调用自己的邮件服务。以下示例中的 `MailGateway` 是应用提供的发送接口。

```java
import com.wind.security.captcha.Captcha;
import com.wind.security.captcha.CaptchaSender;
import com.wind.security.captcha.SimpleCaptchaType;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class EmailCaptchaConfiguration {
    interface MailGateway {
        void sendCode(String address, String code);
    }

    @Bean
    CaptchaSender emailCaptchaSender(MailGateway mail) {
        return new CaptchaSender() {
            @Override
            public boolean supports(Captcha.CaptchaType type) {
                return type == SimpleCaptchaType.EMAIL;
            }

            @Override
            public void send(Captcha captcha) {
                mail.sendCode(captcha.owner(), captcha.value());
            }
        };
    }
}
```

1. 邮件发送入口调用 `manager.send(SimpleCaptchaType.EMAIL, SimpleUseScene.REGISTER, email)`。管理器规范化接收方标识并保存验证码，再交给第一个支持该类型的发送器。供应商投递失败应由发送器抛出异常。
2. 注册入口调用 `manager.verify(submittedCode, SimpleCaptchaType.EMAIL, SimpleUseScene.REGISTER, email)`。调用正常返回后再继续注册。类型、场景和接收方必须与发送时一致。
3. 校验成功会删除验证码。错误尝试达到上限或超过有效期也会失效。重发有效邮箱验证码时，管理器可复用已保存的值及原到期时间，发送接口应只向客户端回执发送结果。

发送前验证码已经保存。通过发送限制后，管理器先记录本次发送请求，再选择发送器并调用；没有匹配的发送器或投递抛错时，不会自动撤销验证码和这次发送记录。只有发送器正常返回，才增加验证码自身的 `sendTimes`；同步返回也不等于用户已收到。发送入口应返回实际失败，避免把已生成验证码当作已送达。

### 常用配置与部署

邮箱使用 `wind.security.captcha.email.*`，短信使用 `wind.security.captcha.mobile-phone.*`。两组默认值相同，但独立绑定并按验证码类型生效；修改邮箱配置不会改变短信配置。

| 属性 | 默认值 | 生效位置 |
| --- | --- | --- |
| `wind.security.captcha.enabled` | `true` | 设为 `false` 关闭验证码自动装配 |
| `wind.security.captcha.group` | `DEFAULT` | 验证码与发送计数使用的缓存分组 |
| `wind.security.captcha.verification-ignore-case` | `true` | 校验时忽略大小写，输入会去除首尾空格 |
| `wind.security.captcha.email.length`<br>`wind.security.captcha.mobile-phone.length` | 各为 `6` | 邮箱、短信验证码各自的长度 |
| `wind.security.captcha.email.effective-time`<br>`wind.security.captcha.mobile-phone.effective-time` | 各为 `10m` | 邮箱、短信验证码各自的有效期 |
| `wind.security.captcha.email.max-allow-verification-times`<br>`wind.security.captcha.mobile-phone.max-allow-verification-times` | 各为 `3` | 邮箱、短信验证码各自允许的验证失败次数 |
| `wind.security.captcha.email.flow-control.window`<br>`wind.security.captcha.mobile-phone.flow-control.window` | 各为 `1h` | 按类型、接收方统计发送次数的窗口，各类型跨场景共用计数 |
| `wind.security.captcha.email.flow-control.speed`<br>`wind.security.captcha.mobile-phone.flow-control.speed` | 各为 `5` | 对应窗口内允许的发送次数 |
| `wind.security.captcha.email.mx-allow-generate-times-of-user-with-day`<br>`wind.security.captcha.mobile-phone.mx-allow-generate-times-of-user-with-day` | 各为 `10` | 各类型的发送记录计数上限；默认存储的统计区间见下文 |
| `wind.security.captcha.picture.length` / `effective-time` / `max-allow-verification-times` | `4` / `3m` / `1` | 默认输出 160 × 50 PNG |
| `wind.security.captcha.qr-code.effective-time` / `max-allow-verification-times` | `3m` / `15` | 用于已注册的二维码生成器 |

项目已有 `CaptchaStorage` 时自动装配会使用它。否则 `CacheCaptchaStorage` 使用 Spring `CacheManager`，缺少该 Bean 时创建进程内的 `ConcurrentMapCacheManager`。多实例部署要让发送与校验访问同一份状态。单实例也可能并发校验；默认的读取、比对和删除不是原子消费，仅换成共享缓存不能保证同一码只成功一次，所需并发控制由应用实现。默认缓存将发送记录按服务器本地日期及小时分桶。严格的滚动窗口或全天配额应交给满足该口径的实现。

验证码到期由管理器检查 `expireTime`，默认存储没有同步设置缓存 TTL。未再次访问的过期记录能否自动清理，取决于实际 `CacheManager` 的淘汰策略；部署时分别设置验证码有效期与存储清理方式。

## 在敏感方法执行前检查 MFA

MFA（多因子认证）通过两个或以上不同类别的因素证明身份：知识因子是用户知道的密码或 PIN，持有因子是用户持有的认证器或令牌，生物因子是指纹等特征。TOTP 是持有因子的一种方式，认证器与服务器共享密钥，按时间步计算动态码；生成动态码不需要两端实时通信，提交业务请求仍需连接服务。它不依赖短信投递，但绑定、密钥保护和账号恢复仍需应用维护，因子选择应依据场景和用户可用条件。

本模块用于已认证用户执行敏感操作前的补充验证（step-up）：拦截器查询本场景的有效状态，没有状态时校验一个请求因子，再保存状态并执行方法。是否满足多因素要求，由应用根据首次登录方式、已绑定因子和场景策略判断；重复同一类因子不自动成为多因素认证。验证码管理器只负责某条验证码的生成和消费。应用需提供已认证用户 ID 的供应者、检查凭证与因子适用性的 `MultiFactorAuthenticator`，以及保存认证状态和有效期的 `MultiFactorAuthenticationStateManager`。

在具有 Spring AOP 自动代理的 Servlet 应用中注册以下 Advisor。示例 `CurrentUser.id()` 应读取服务端已经认证的主体。被保护的业务方法标记 `@MultiFactorAuthentication("CHANGE_EMAIL")`，从 Spring 代理入口调用。注解可放在接口方法或实现方法上；下例切点启用接口和父方法查找，使 JDK 接口代理与类代理都能匹配。拦截器解析实际目标方法及泛型桥接方法，优先采用实现方法的注解；同类内部直接调用不会经过该代理。

```java
import com.wind.security.mfa.MultiFactorAuthenticationStateManager;
import com.wind.security.mfa.MultiFactorAuthenticator;
import com.wind.security.mfa.aop.MultiFactorAuthentication;
import com.wind.security.mfa.aop.MultiFactorAuthenticationMethodInterceptor;
import java.io.Serializable;
import org.springframework.aop.Advisor;
import org.springframework.aop.support.DefaultPointcutAdvisor;
import org.springframework.aop.support.annotation.AnnotationMatchingPointcut;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class MfaMethodConfiguration {
    interface CurrentUser {
        Serializable id();
    }

    @Bean
    Advisor mfaAdvisor(MultiFactorAuthenticator verifier,
                       MultiFactorAuthenticationStateManager states,
                       CurrentUser currentUser) {
        var pointcut = new AnnotationMatchingPointcut(null, MultiFactorAuthentication.class, true);
        var advice = new MultiFactorAuthenticationMethodInterceptor(verifier, states, currentUser::id);
        return new DefaultPointcutAdvisor(pointcut, advice);
    }
}
```

### 绑定并验证 TOTP

应用为 `GoogleTotpAuthenticator` 提供 `ICredentialRepository`，使凭证对应已认证主体的用户 ID，再用 `new Totp2FasAuthenticator(scene -> totpAuthenticator)` 接入验证器；factory 可按场景选择不同的 TOTP 实现。默认配置为 6 位码、512 bit 随机密钥、Base32 编码、HMAC-SHA256、30 秒一个时间步。窗口大小为 3，表示接受当前时间步及前后各一步的匹配码；它不是重试次数，也不是 MFA 状态的有效期。使用自定义配置时，应用应同时核对所选认证器对算法、位数和时间步的支持，并保持服务器时钟准确。

调用 `generateBindingQrCode(userId, showName, issuer)` 时，`showName` 是认证器里显示的账户名，`issuer` 是颁发方名称，无需填写 URL。先检查展示名非空、颁发方名称不含冒号。方法每次创建新凭据并调用仓储的 `saveUserCredentials`，随后才生成二维码；因此展示参数或二维码生成失败，也不能假设凭据未保存。返回值是本地生成的 300 × 300 PNG 的裸 Base64，应用展示时按 PNG 处理；它不是图片地址，也没有 `data:image/png;base64,` 前缀。

绑定入口先确认当前主体和绑定资格，将新凭据保存为待确认状态，再向该用户展示二维码。用户扫码后提交当期码，应用用待确认密钥验证，通过后才启用因子。已有绑定的重绑需先核验资格；重新展示二维码不能直接覆盖有效密钥，取消或超时应保留原有效因子。待确认、启用、取消及恢复流程由宿主仓储和业务流程提供。二维码包含共享密钥，应与密钥同等保护，避免进入日志或公共缓存。

提交 TOTP 时，入口按当前配置检查位数与十进制字符，并保留前导零；默认要求 6 位数字。当前实现将字符串转为整数后交给认证库，不替代输入格式验证。验证失败时不启用绑定、不执行业务，可让用户核对账号和设备时间，取得新时间步的码后重试。时间窗内的成功码不会由该实现自动消费；需要拒绝重复成功挑战的业务，应由宿主实现与验证流程一致的原子防重放控制。

### 将设备标识带入 MFA 请求

使用 Wind Middleware 的 Spring Boot Servlet 宿主时，引入 `com.wind.middleware:wind-server`，版本沿用宿主的 Wind 4.1 依赖管理。只扫描业务包的应用在配置类上加 `@Import(com.wind.server.configuration.WebFilterConfiguration.class)`。该配置在 `wind.server.filter.trace-filter.enabled=true`（默认）时注册请求上下文过滤器和 `com.wind.web.trace.TraceFilter`。后者在请求链内将来源 IP 和 `Wind-Device-Id` 写入 trace，MFA 拦截器从 trace 取得这两项值用于限流，并按用户 ID、场景和设备 ID 查询认证状态。即使已有有效认证状态，拦截器仍需当前 Servlet 请求、来源 IP 和设备 ID；缺少后两项会在构造限流资源时失败。宿主应在入口建立这些上下文，并按部署拓扑校验代理传入的来源信息。

首次引入 `wind-server` 时，启动容器还需有与数据源匹配的 `PlatformTransactionManager`。具体本地配置见 Wind Middleware 的[启动步骤](https://github.com/fengwuxp/wind-middleware/blob/main/docs/getting-started/quickstart.md#项目启动)。已有宿主则复用其事务配置和请求上下文入口。

沿用[过滤链示例](authentication.md#将-http-请求接入功能权限判断)，宿主在 `WebRequestAuthorityLoader` 中为 `POST /api/account/change-email` 登记修改邮箱所需的功能权限。下例使用已登录且具备该权限的用户。请求通过 HTTP 授权后，应用才通过 Spring 代理调用标记 `@MultiFactorAuthentication("CHANGE_EMAIL")` 的方法。示例只展示请求头，设备 ID 和动态码替换为实际值。Cookie 登录应用还需携带 CSRF Token。

```http
POST /api/account/change-email HTTP/1.1
Authorization: Bearer <access-token>
Wind-Device-Id: browser-installation-42
Wind-Device-Type: MAC
Mfa-Type: TOTP
Mfa-Code: 123456
```

`Wind-Device-Id` 标识本次使用的设备实例，但客户端提供的标识本身不证明物理设备身份。`Wind-Device-Type` 是设备类别，开启按设备类型分区时用于选择令牌存储分区。签发与验证应使用一致的设备类别，已绑定设备的令牌还须携带原设备标识，详见 [JWT 设备分区与设备绑定](authentication.md#设备分区与设备绑定)。需再次验证时提交 `Mfa-Type`（`TOTP`、`SMS` 或 `EMAIL`，区分大小写）和 `Mfa-Code`。库不替应用选择默认因子。

### 选择因子并管理认证状态

验证请求携带当前用户 ID、场景、因子类型和验证码。应用的验证器应按该用户已绑定的因子和本场景允许的类型校验。多种因子可通过 `CompositeMultiFactorAuthenticator` 装配，它只调用第一个支持请求类型的验证器；不是要求所有因子都通过，也不会在该验证器失败后继续尝试其他实现。单独注入验证器时，同样要在 `verify` 或入口检查类型，拦截器不会调用其 `supports`；组合器自身的 `supports` 返回值也不能用作可用因子清单。短信及邮箱验证器由应用实现，将用户 ID 映射到已绑定的接收方，再按本次场景委托 `CaptchaManager` 校验。

状态查询、保存和撤销使用同一 `ownerKey`。该对象可携带用户、场景、IP 和设备 ID，但默认拦截器及 `MultiFactorAuthenticationOwnerKey.of(userId, scene)` 都不设置 IP，字符串键中的 IP 部分为 `UNKNOWN`，实际按用户、场景和设备实例复用；来源 IP 用于限流，换 IP 不会由此强制重验。键中也没有因子类型：同一键的有效状态会跳过新的因子校验。需要更高验证要求时，应采用独立场景或撤销原状态；共享存储中的应用、租户命名空间，以及自定义键的附加信息，由宿主状态管理实现一致处理。

拦截器校验通过后调用 `authenticate(ownerKey)`，将 `ttl=null` 交给状态管理器，使用宿主实现的默认期限。比如业务可选择 5 分钟内复用，但这不是模块默认值。应用可用 Redis 或数据库保存共享状态，并保证过期、并发和跨实例查询语义；模块没有内置这些存储实现。登出、冻结、重绑或撤销认证时，由应用调用 `unAuthenticate(ownerKey)` 并清理应失效的状态。状态先于业务方法执行写入，业务失败是否撤销由应用决定；业务权限仍需独立检查。

MFA 接入了 Sentinel 资源入口，以用户 ID、来源 IP、设备 ID 作为参数，但不自带尝试次数或限流阈值。宿主需配置并验证实际规则，不能仅凭引入模块就认定已具备所需的防暴力尝试策略。

### 扩展认证方式与登录流程

按场景强制指定因子、由风险判断触发补充验证，可由宿主的入口策略、验证器和状态管理器协作实现。新增因子时，除实现 `MultiFactorAuthenticator` 外，还须处理当前固定枚举和 `Mfa-Type` 解析边界；仅增加一个生物认证等验证器类，不会使现有 HTTP 协议自动接受新类型。自定义设备指纹或其他上下文也需明确其可信来源，并在查询、写入和撤销时采用一致映射，不能仅增加字段就承诺强一致或防绕过。

登录时的挑战流程另由宿主实现：先完成首个因素验证，判断用户是否启用 MFA 及本次登录策略，再决定发起挑战还是完成登录；要求 MFA 时，额外因子通过前不能授予完整登录状态。`MultiFactorAuthenticationToken` 和 `MfaUnAuthenticationException` 提供 Spring Security 扩展类型，但没有自动接通 Filter、Provider 或登录挑战响应。敏感方法 Advisor 的示例不能代替这条登录接线。是否提供恢复码、恢复资格和因子解绑，也由应用定义。

## 将验证结果交给客户端

当前方法拦截器负责阻止未满足 MFA 的调用，没有定义统一的 HTTP 挑战协议。在 `SentinelFlowLimitUtils.limit` 的执行块内，`BaseException` 原样传播，限流转换为 `TO_MANY_REQUESTS`，其他异常（包括枚举和数字解析失败）包装为 `COMMON_ERROR` 的 `BaseException`，原异常保留在 cause 中。请求上下文读取、限流资源构造及后续业务方法执行不属于这段异常包装。应用按明确的业务错误码处理，不能把通用错误都当成二次认证失败或匹配异常消息文本。

宿主可以约定下面的响应。状态码、错误码及字段属于应用协议，接入时需在自己的接口适配层实现。

| 结果 | 响应示例 | 处理位置 |
| --- | --- | --- |
| 已登录、当前用户/场景/设备没有有效状态，也未提交因子 | `403`，`code=MFA_REQUIRED`，附场景及允许因子 | 进入受保护方法前，按同一 `ownerKey` 查询状态；没有状态且未提交因子时返回挑战，不执行业务 |
| 因子类型不被本场景允许，或格式不合法 | `400`，`code=MFA_INPUT_INVALID` | 接口层检查类型白名单及格式，避免将任意字符串直接交给枚举和数字解析 |
| 因子格式合法但校验失败 | `403`，`code=MFA_REJECTED` | 验证器抛出带 MFA 业务错误码的 `BaseException` 或其子类，由宿主处理器转换 |
| 验证通过 | 返回业务接口的正常响应 | 拦截器保存认证状态并继续执行；后续相同用户/场景/设备可在有效期内复用 |

例如，宿主在需要二次验证时返回：

```json
{"code":"MFA_REQUIRED","scene":"CHANGE_EMAIL","allowedFactors":["TOTP"]}
```

客户端据此展示因子输入，用户提交后携带 `Mfa-Type`、`Mfa-Code` 再次请求原接口。接口预检查只校验状态、允许类型和输入格式，验证码由验证器执行一次，避免在进入拦截器前消费验证码。允许因子从当前用户的绑定记录和业务场景取得，用户 ID 始终取已认证主体。

需要映射为 `MFA_REJECTED` 时，验证器抛出的异常应继承 `BaseException` 并携带应用定义的 `ExceptionCode`；宿主按 `getTextCode()` 或该子类处理，异常通过限流包装后仍会保留。验证器内的普通自定义异常及 `MfaUnAuthenticationException` 会被包成 `COMMON_ERROR`，不能假设原类型直接到达处理器。身份存储不可用、服务超时和限流沿各自的故障响应处理，不转换成错误验证码。

## 核验接线

- 在有效期内按相同类型、场景和接收方校验真实发送的验证码，首次成功后再提交应失败。多实例时让 A 发送，B 首次校验成功，再回到 A 复用同一码，应因已消费而失败。只看 B 拒绝复用，无法排除 B 从未读到该码的情况。这组顺序请求不能证明并发下的原子消费。
- 使用已登录且有路由权限的用户，从 HTTP 入口调用带 MFA 注解的方法。按应用实际采用的代理类型、注解位置及泛型桥接方法核验。状态为空时，缺少凭证、错误凭证或不允许的类型均应阻止业务。上下文缺失、状态存储故障和限流应进入各自的错误响应。
- **验证状态复用**。首次提交有效因子，确认业务方法执行一次。保持用户、设备和场景不变，在有效期内省略因子再次请求，应能通过，验证器调用次数保持不变。多实例部署时让另一实例处理第二次请求。
- **验证状态隔离**。趁原状态仍有效，分别只换用户、场景或设备。新组合应没有可复用的状态。每次都用有相应权限的账号和有效令牌，通过登录和路由授权后应再次收到 MFA 挑战。换设备时要用新设备的有效令牌，沿用原设备绑定的令牌会先被 JWT 校验拒绝。
- **验证状态失效**。回到原用户、设备和场景，使用有效的登录凭据。分别在状态自然过期和主动撤销后重试，确认需要重新验证。
- 验证 **TOTP 绑定**时，用实际选用的认证器扫描待确认二维码，以当期码确认绑定，再用新时间步的动态码完成一次受保护操作。错误的动态码不得启用绑定，取消重绑应保留原有效因子。
- 仅当宿主要求同一凭据在同一时间步只能验证成功一次时，才单独测试 **TOTP 防重放**。顺序和并发两组测试各选一个新的时间步，从无可复用 MFA 状态开始。每组让两个独立挑战提交同一码，确认两次都进入验证器。顺序测试可在首次成功后仅撤销可复用的 MFA 状态，保留防重放记录。并发测试让两次请求都在状态写入前进入验证器。每组应仅一次通过，另一次因重放被拒绝。
- 接入登录挑战时，分别核对未启用 MFA、需要挑战、验证失败和验证通过的路径，确认挑战完成前没有完整登录状态。
