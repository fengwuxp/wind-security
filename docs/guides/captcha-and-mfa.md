# 接入验证码与多因子认证

邮箱注册、图片校验等场景使用 `com.wind.security:wind-security-captcha`。已登录用户为某项敏感操作再次证明身份时，使用 `com.wind.security:wind-security-mfa`。两个模块可独立引入。项目已导入 Wind Security BOM 时，各模块依赖可省略版本号。

## 选择验证码类型

一条验证码关联接收方或会话标识 `owner`、使用场景 `useScene` 和类型 `type`。生成器决定答案、展示内容、有效期与校验次数，管理器用这三项标识保存状态。邮件和短信由发送器投递，图片和二维码由应用展示。用户提交答案时，管理器按原标识校验并消费；使用验证码作 MFA 因子时，应用还需把验证结果绑定到本次已认证用户和敏感操作。

| 类型 | 生成与交付 | 默认有效期 / 可尝试次数 |
| --- | --- | --- |
| 邮箱 `EMAIL` | 内置生成器产生 6 位数字，应用注册邮件发送器，将 `captcha.value()` 投递到邮箱 | 10 分钟 / 3 次 |
| 手机短信 | 内置生成器和流控使用 `SMS`，应用注册支持该类型的短信发送器 | 内置生成器为 6 位数字，10 分钟 / 3 次 |
| 图形 `PICTURE` | 内置生成器产生 4 个字符。应用将 `generate(...).content()` 交给前端展示，服务端保留答案 | 3 分钟 / 1 次，默认 160 × 50 PNG |
| 二维码 `QR_CODE` | 应用注册 `QrCodeCaptchaContentGenerator` 并提供 `Supplier<String>` 和 `QrCodeCaptchaProperties`。生成器把该值编码为 Base64 图片，应用约定扫码后的确认流程 | 3 分钟 / 15 次 |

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

项目已有 `CaptchaStorage` 时自动装配会使用它。否则 `CacheCaptchaStorage` 使用 Spring `CacheManager`，缺少该 Bean 时创建进程内的 `ConcurrentMapCacheManager`。多实例部署要让发送与校验访问同一份状态，并由应用存储或并发控制保证所需的单次消费语义。默认缓存将发送记录按服务器本地日期及小时分桶。严格的滚动窗口或全天配额应交给满足该口径的实现。

## 在敏感方法执行前检查 MFA

MFA 要求当前用户在指定操作场景补充一个认证因素。验证码管理器负责某条码的生成和消费。MFA 拦截器先查询该用户在本场景的认证状态，需挑战时才读取请求头并调用验证器。应用需提供已认证用户 ID 的供应者、检查凭证与因子适用性的 `MultiFactorAuthenticator`，以及保存认证状态和有效期的 `MultiFactorAuthenticationStateManager`。

TOTP 可以用 `new Totp2FasAuthenticator(scene -> totpAuthenticator)` 接入。应用为 `GoogleTotpAuthenticator` 提供 `ICredentialRepository`，按用户保存绑定凭证。其默认配置使用 6 位码、Base32 密钥、HMAC-SHA256 和大小为 3 的时间窗口。

`generateBindingQrCode` 每次都会创建新凭据并立即调用仓储的 `saveUserCredentials`，然后返回 PNG 的 Base64 内容。应用应将新凭据保存为待确认状态，首次验证通过后再启用；已有绑定需要先核验重绑资格，不能在重新显示二维码时直接覆盖有效密钥。待确认凭据的校验、启用和取消由宿主仓储及绑定流程安排，取消时保留原有效因子。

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

### 将设备标识带入 MFA 请求

使用 Wind Middleware 的 Spring Boot Servlet 宿主时，引入 `com.wind.middleware:wind-server`，版本沿用宿主的 Wind 4.1 依赖管理。只扫描业务包的应用在配置类上加 `@Import(com.wind.server.configuration.WebFilterConfiguration.class)`。该配置在 `wind.server.filter.trace-filter.enabled=true`（默认）时注册请求上下文过滤器和 `com.wind.web.trace.TraceFilter`。后者在请求链内将来源 IP 和 `Wind-Device-Id` 写入 trace，MFA 拦截器从 trace 取得这两项值用于限流，并按用户 ID、场景和设备 ID 查询认证状态。

首次引入 `wind-server` 时，启动容器还需有与数据源匹配的 `PlatformTransactionManager`。具体本地配置见 Wind Middleware 的[启动步骤](https://github.com/fengwuxp/wind-middleware/blob/main/docs/getting-started/quickstart.md#项目启动)。已有宿主则复用其事务配置和请求上下文入口。

下面展示已登录客户端请求宿主受保护方法时的请求头。替换为实际设备 ID、当前验证码及宿主接口，同时沿用服务的登录凭据。此例采用只从 Authorization 头取凭证的 API；Cookie 登录应用还需携带其 CSRF Token，见[过滤链条件](authentication.md#将-http-请求接入功能权限判断)。

```http
POST /account/change-email HTTP/1.1
Authorization: Bearer <access-token>
Wind-Device-Id: browser-installation-42
Wind-Device-Type: MAC
Mfa-Type: TOTP
Mfa-Code: 123456
```

`Wind-Device-Id` 标识本次使用的设备实例。`Wind-Device-Type` 是设备类别，Wind 默认 JWT 服务用它选择令牌存储分区。使用该服务时，签发与验证应使用一致的设备类别，详见[JWT 认证接入](authentication.md)。MFA 按设备实例复用状态。已有有效状态时继续调用，需再次验证时才读取 `Mfa-Type`（`TOTP`、`SMS` 或 `EMAIL`）和 `Mfa-Code`。应用的验证器应按该用户已绑定的因子和本场景允许的类型校验。校验通过后状态管理器按其默认有效期记录状态。缺少必要请求头、不支持的类型、凭证错误或限流都会中止调用。

多种因子可通过 `CompositeMultiFactorAuthenticator` 装配，它使用第一个支持请求类型的验证器。短信及邮箱验证器由应用实现，可将用户 ID 映射到已绑定的接收方，再按本次场景委托 `CaptchaManager` 校验。登出或撤销认证时，应用通过 `unAuthenticate(ownerKey)` 清理相应状态。业务入口仍需独立检查用户是否有权执行该操作。

## 将验证结果交给客户端

当前方法拦截器负责阻止未满足 MFA 的调用，没有定义统一的 HTTP 挑战协议。验证过程包在 `SentinelFlowLimitUtils.limit` 中：`BaseException` 原样传播，限流转换为 `TO_MANY_REQUESTS`，其他异常（包括枚举和数字解析失败）包装为 `COMMON_ERROR` 的 `BaseException`，原异常保留在 cause 中。应用按明确的业务错误码处理，不能把通用错误都当成二次认证失败或匹配异常消息文本。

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

需要映射为 `MFA_REJECTED` 时，验证器抛出的异常应继承 `BaseException` 并携带应用定义的 `ExceptionCode`；宿主按 `getTextCode()` 或该子类处理，异常通过限流包装后仍会保留。普通自定义异常会被包成 `COMMON_ERROR`，不能假设原类型直接到达处理器。身份存储不可用、服务超时和限流沿各自的故障响应处理，不转换成错误验证码。

## 核验接线

- 验证码先走两次请求。在同一个类型、场景和接收方下校验真实发送的值，第一次成功后再次提交应失败。应用跨实例时让第二次请求落到另一实例，检查缓存分组和存储是否共享。
- 对带 MFA 注解的方法使用已登录用户从 HTTP 入口发起请求。按应用实际采用的接口代理或类代理、接口或实现方法上的注解位置验证；泛型服务还需覆盖桥接方法。状态为空时检查缺少或错误凭证会阻止业务动作。有效凭证应调用一次业务方法，并在指定的状态有效期内按同一身份、设备与场景复用。撤销状态后重新触发验证。
