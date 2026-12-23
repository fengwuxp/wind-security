# 模块与自动配置参考

本页对应 Wind Security `4.1.0-SNAPSHOT`、JDK 25。五个业务依赖的 Maven groupId 均为 `com.wind.security`。使用多个模块时可导入 `wind-security-dependencies`，再在 `dependencies` 中逐项声明所需模块。

```xml
<dependencyManagement>
    <dependencies>
        <dependency>
            <groupId>com.wind.security</groupId>
            <artifactId>wind-security-dependencies</artifactId>
            <version>4.1.0-SNAPSHOT</version>
            <type>pom</type>
            <scope>import</scope>
        </dependency>
    </dependencies>
</dependencyManagement>
```

## 按任务选模块

| 任务 | Artifact | 使用条件 |
| --- | --- | --- |
| 编写功能权限或单对象数据权限适配 | `wind-security-core` | 实现 `WindSecurityAccessOperations` 或 `WindDataAccessOperations`。角色、权限及当前主体授权范围由应用提供 |
| 签发、解析 RS256 令牌 | `wind-security-jwt` | 通过 `JwtTokenCodec.builder()` 提供 RSA 密钥对、issuer、audience 和有效期。需要检查当前会话是否已撤销时，选用下一行的认证服务 |
| 在 Spring Boot Servlet 应用中管理访问与刷新令牌，按请求匹配权限 | `wind-security-authentication` | 已依赖 core、jwt 和 Spring Security Web。宿主注册令牌状态存储，配置认证入口和过滤链 |
| 生成、发送、核验场景验证码 | `wind-security-captcha` | 使用 `CaptchaManager`。应用为短信、邮件等需送达用户的类型提供 `CaptchaSender`，并为多实例部署选择共享存储 |
| 对特定动作检查额外认证因子 | `wind-security-mfa` | 宿主提供因子验证和状态管理，按受保护方法注册拦截器。使用 TOTP 时还需维护用户凭证 |

根项目 `wind-security` 和 `wind-security-dependencies` 的打包类型均为 POM。前者聚合构建，后者管理上表模块的版本。`tests` 承载仓库的跨模块行为验证。宿主应用的 Spring Boot 依赖管理负责 `spring-boot-starter-security` 的版本。

## Spring Boot 创建哪些 Bean

`authentication` 和 `captcha` 分别声明了 Boot 自动配置入口。两个入口各自读取自己的启用条件，例如只关闭认证模块时，验证码的开关仍由 `wind.security.captcha.enabled` 控制。

| Bean 或能力 | 创建条件及默认行为 |
| --- | --- |
| `JwtProperties`、`JwtTokenCodec` | `wind.security.enabled` 和 `wind.security.jwt.enabled` 默认均为 `true`。默认配置创建属性 Bean，再用其中的 RSA 密钥创建编解码器 |
| `AuthenticationTokenCodecService` | 容器同时存在 `JwtTokenCodec` 和 `AuthenticationTokenUserMapFactory` 时创建。应用可显式注册内置 Caffeine 工厂，或提供适合部署拓扑的共享工厂 |
| `AuthenticationTokenKeyGenerator` | 缺少应用实现时取令牌的 `subject`。替换后，签发、校验和撤销应定位到相同用户键 |
| `WindSecurityAccessOperations`、`WebRequestAuthorizationManager` | 缺少前者时默认提供角色前缀为 `ROLE_` 的实现。只有容器中存在 `WebRequestAuthorityLoader` 才创建请求权限管理器，宿主将其接入过滤链 |
| `WindAuthenticationProperties`、`RequestParameterEncryptor` | `wind.security.authentication.crypto.enabled` 默认 `true`，控制请求参数加密属性的注册。认证自动配置创建加密器监听器，它在应用启动时读取这组密钥 |
| `LockFactory` | 认证自动配置检测到缺少 `LockFactory` 时提供进程内 `JdkLockFactory` |
| `CaptchaManager` | `wind.security.captcha.enabled` 默认 `true`。验证码自动配置在有 `CaptchaContentGenerator`、`CaptchaStorage` 时组装管理器，并收集容器内的发送器。缺省使用进程内 `ConcurrentMapCacheManager` 和 `CacheCaptchaStorage`；短信／邮件发送器和二维码生成器由应用注册 |
| MFA 方法拦截 | 由宿主注册拦截器和 Advisor，提供当前主体、因子与完成状态。直接使用注解前先完成方法代理的接线 |

## 常用配置键

| 配置键 | 默认值与取值 |
| --- | --- |
| `wind.security.jwt.issuer`、`wind.security.jwt.audience` | 初始为空。签发服务按宿主的颁发方和接收方配置 |
| `wind.security.jwt.rsa-public-key`、`wind.security.jwt.rsa-private-key` | 初始为空。使用单行 Base64 编码的 X.509 公钥和 PKCS#8 私钥 |
| `wind.security.jwt.effective-time`、`wind.security.jwt.refresh-effective-time` | 分别为 `2h`、`3d` |
| `wind.security.jwt.header-name` | 默认 `Authorization`。[过滤链示例](../guides/authentication.md#将-http-请求接入功能权限判断)直接读取 `HttpHeaders.AUTHORIZATION`。自定义头名时，须同步修改过滤器和客户端 |
| `wind.security.jwt.allow-multi-device-per-type` | `false`。设为 `true` 时，内置 Caffeine 映射按设备类型分区 |
| `wind.security.role-prefix` | 属性默认 `ROLE_`。当前自动配置构造默认权限操作实现时直接传入 `ROLE_`。使用自定义前缀请注册 `WindSecurityAccessOperations` |
| `wind.security.authentication.crypto.rsa-public-key`、`wind.security.authentication.crypto.rsa-private-key` | 初始为空。启用登录请求参数加密时填写，独立于 JWT 密钥配置 |
| `wind.security.captcha.group`、`wind.security.captcha.verification-ignore-case` | 分别为 `DEFAULT`、`true`。验证码类型各有有效期、尝试次数及发送限制 |

认证、请求授权与令牌撤销的完整示例见[认证接入指南](../guides/authentication.md)。验证码各类型默认值、发送器以及 MFA 代理示例见[验证码与 MFA 指南](../guides/captcha-and-mfa.md)。
