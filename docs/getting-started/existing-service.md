# 在现有 Servlet 服务中接入

本文从一个已经能启动并响应 HTTP 请求的 Spring Boot Servlet 服务开始，接通令牌签发、请求身份、功能权限和退出撤销。也可以先用 Wind Middleware 的 Archetype 创建服务，完成其 [Quick Start](https://github.com/fengwuxp/wind-middleware/blob/main/docs/getting-started/quickstart.md) 中的启动步骤，再接入本页。

Wind 提供令牌与权限组件。账号来源、登录凭证校验、业务路由及权限分配沿用应用自己的实现。接入过程中选择一个已有的只读业务接口验证，接口路径按应用实际情况使用。

## 准备环境与依赖

当前分支使用 JDK 25，依赖基线为 Spring Boot 4.1。先通过 `mvn -version` 确认 JDK，并确保 Maven 仓库可以解析 Wind `4.1.0-SNAPSHOT`。应用保留自己的 Spring Boot 依赖管理，将以下依赖加入服务启动模块的 POM。已导入 Wind Security BOM 时可省略认证模块版本。[BOM 与模块参考](../reference/modules.md)

```xml
<dependencies>
    <dependency>
        <groupId>com.wind.security</groupId>
        <artifactId>wind-security-authentication</artifactId>
        <version>4.1.0-SNAPSHOT</version>
    </dependency>
    <dependency>
        <groupId>org.springframework.boot</groupId>
        <artifactId>spring-boot-starter-security</artifactId>
    </dependency>
</dependencies>
```

## 配置密钥与令牌状态存储

在启动模块的 `application.properties` 或等效配置来源中设置 `wind.security.jwt.rsa-public-key` 和 `wind.security.jwt.rsa-private-key`，分别使用 Base64 编码的 X.509 公钥和 PKCS#8 私钥。参与同一身份校验的实例使用匹配的密钥配置，密钥材料由运行环境提供。只使用 JWT 签名、不使用登录请求加密时，设置 `wind.security.authentication.crypto.enabled=false`。[完整配置](../guides/authentication.md#安装与配置)

在应用扫描范围内注册 `AuthenticationTokenUserMapFactory` Bean。单实例可用内置 Caffeine 工厂；多实例需要共享有效令牌的映射，才能得到一致的校验和撤销结果。启动后应能注入 `AuthenticationTokenCodecService`。[存储 Bean 与期限](../guides/authentication.md#注册令牌状态存储)

## 在真实登录流程中签发令牌

由应用已有登录入口验证账号、密码或其他登录凭证。验证成功后，使用服务端确认的用户 ID 构造 `WindAuthenticationUser`，调用 `generateToken(user)` 签发访问令牌；需要刷新时，再调用 `generateRefreshToken(user.id())`。将返回对象的 `tokenValue()` 放入应用的登录响应。

客户端保存返回的令牌。业务请求在 `Authorization` 头中显式携带 `Bearer <访问令牌>`。访问令牌过期后，客户端不带该头，向宿主的[刷新入口](../guides/authentication.md#访问令牌过期后如何刷新)单独提交原始刷新令牌。宿主用 `parseAndValidateRefreshToken` 校验令牌，按返回的主体标识重新核实账号及权限，再按会话策略签发新令牌。不要把客户端提交的用户 ID 或权限直接作为已验证身份。[签发与校验调用](../guides/authentication.md#签发校验与退出)

## 接入请求身份与权限

在应用的 Spring Security 配置中完成以下连接。

1. 注册权限加载 Bean：`CurrentAuthorities` 按已经校验的用户查询当前有效权限；`WebRequestAuthorityLoader` 按请求方法与路径返回该业务路由要求的权限。前者是认证指南示例中由应用定义的接口，后者是 Wind 提供的接口。
2. 按[过滤链配置](../guides/authentication.md#将-http-请求接入功能权限判断)注册 Bearer 过滤器。它调用 `parseAndValidateToken` 校验访问令牌，结合可信权限构造已认证的 Spring `Authentication`。
3. 让登录入口和启用的刷新入口在没有访问令牌时可达，分别校验登录凭证和刷新令牌。示例中两者都在 `/public/**` 下。为 `/api/**` 业务路由同时配置“已认证”和功能权限检查。空权限列表在 Wind 请求权限管理器中表示允许访问，因此不能靠它单独保证必须登录。

过滤链示例适用于客户端显式提交凭证的 API，明确关闭 CSRF、表单登录和 HTTP Basic，并设置无状态会话。应用使用 Cookie 等浏览器自动携带的凭证时，保留 CSRF 防护并让写请求携带 CSRF Token。应用自己的 Session 或登录机制需要与该过滤链一起确定，不能仅因使用 JWT 就关闭 CSRF。

功能权限通过后，具体业务对象仍按应用的对象访问规则检查；列表、统计和导出在取数时应用允许范围。[功能权限与对象访问](../guides/authorization.md)

## 在退出入口撤销令牌

退出入口从当前已认证主体取得用户 ID，调用 `revokeAllToken(userId)`，再返回应用约定的退出结果。这个方法撤销当前设备分区、当前用户键上的访问与刷新令牌映射；跨设备或多实例退出需由应用的状态存储支持。签发、访问、刷新与退出使用一致的设备类型和用户键。[设备分区与撤销规则](../guides/authentication.md#签发校验与退出)

## 验证请求结果

在测试环境使用应用真实的登录、退出和只读业务路由，按已接入的能力补测刷新和写入。下表的 `401`、`403` 来自示例过滤链。登录、刷新、退出及对象拒绝的响应沿用应用 API 约定。

| 操作 | 预期结果 |
| --- | --- |
| 不带令牌请求受保护接口 | `401`，业务方法不执行 |
| 用有效账号和凭证登录 | 返回访问令牌；需要刷新时同时返回刷新令牌 |
| 带访问令牌请求该用户有权访问的接口 | `200` 或该接口约定的成功状态，业务数据属于当前用户的允许范围 |
| 已登录的非超级管理员请求已配置非空权限集合的路由，未持有其中任何一项权限 | `403`，业务方法不执行 |
| 已有功能权限且满足该操作的 MFA 要求，但对目标对象无写权限 | [对象写入检查](../guides/authorization.md#单个业务对象的写入)拒绝操作，重新查询确认修改未落库 |
| 错误密码或其他无效登录凭证 | 由真实登录入口拒绝，不签发令牌 |
| 提交有效刷新令牌，同时在 `Authorization` 头中误带过期的访问令牌 | 过滤器先返回 `401`，未进入刷新方法 |
| 去掉 `Authorization`，沿用原设备信息提交有效刷新令牌，账号仍可用 | 获得新访问令牌，能用它访问当前主体有权访问的接口 |
| 不带访问令牌，分别测试刷新令牌缺失、过期、已绑定的设备标识不匹配、账号已停用 | 刷新入口拒绝，不签发新令牌 |
| 用当前凭证退出，再分别验证访问和刷新 | 用退出前的访问令牌请求业务接口应返回 `401`。另发一次不带 `Authorization` 的刷新请求，保留原设备信息，提交退出前仍有效的最新刷新令牌，确认刷新入口拒绝签发 |

启用多实例刷新时，先在 A 登录，保留原设备信息，在 B 提交不带 `Authorization` 的刷新请求。用 B 换发的新访问令牌回到 A，确认能访问同一授权范围内的只读接口。

另起一次登录验证跨实例退出。全程保持账号可用、权限和设备信息不变，在令牌及其映射自然过期前完成，期间不要重新登录或换发令牌。

1. 在实例 A 登录，带访问令牌请求 A 上有权访问的只读接口，确认成功。启用刷新时，在 A 的同一设备上下文中用 `parseAndValidateRefreshToken` 确认刷新令牌有效，暂不签发新令牌。
2. 带原访问令牌在实例 B 退出，确认 B 已识别当前用户并执行撤销。
3. 回到 A，带原访问令牌重试同一个只读接口，应返回 `401`。
4. 启用刷新时，再向 A 单独发起不带 `Authorization` 的刷新请求。提交原刷新令牌，确认请求到达刷新入口，因刷新令牌映射已撤销而拒绝签发。

退出时即使删除访问令牌映射失败，默认服务仍会尝试删除刷新令牌映射。两项结果需分别核对。

写接口还应验证 CSRF 策略是否符合客户端类型。身份和请求权限接通后，再按业务需要接入[验证码与 MFA](../guides/captcha-and-mfa.md)。
