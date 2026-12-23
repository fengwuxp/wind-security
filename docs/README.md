# Wind Security 开发者指南

## 从一次访问理解组件如何协作

| 请求经过的环节 | Security 能提供什么 | 应用需要决定什么 |
| --- | --- | --- |
| 建立身份 | JWT 编解码以及访问令牌、刷新令牌的签发、校验、撤销 | 如何校验登录凭证，用哪个服务端标识代表主体，如何恢复当前有效权限 |
| HTTP 路由授权 | 按请求加载所需权限，检查当前 Spring Security 认证中的角色或 authority | 配置公开与受保护路由，为受保护请求同时检查登录状态和功能权限 |
| 敏感方法调用前的 MFA | 按用户、场景和设备检查认证状态。验证码模块可单独生成、存储和校验验证码 | 选择允许的因子、邮件与短信渠道、状态存储与期限 |
| 检查对象和执行 | 通过类型与 ID 判断单个已存在资源的读写许可，以及一批目标是否全部获准 | 由 IAM 解析当前有效授予，由资源域核验对象事实；列表在取数前过滤，更新在业务事务中处理 |

表中顺序对应[过滤链示例](guides/authentication.md#将-http-请求接入功能权限判断)。请求通过 HTTP 授权后，才会调用带有 [MFA 拦截器](guides/captcha-and-mfa.md#在敏感方法执行前检查-mfa)的业务方法。若同时使用方法级授权，拦截器的先后取决于应用的代理配置。复用有效的 MFA 状态时，功能和对象权限仍须按本次访问检查。

## 按开发任务阅读

- 为已有的 Spring Boot Servlet 应用选依赖，并完成从签发到撤销的首次接线。[接入已有服务](getting-started/existing-service.md)
- 配置 RSA、令牌期限、设备分区和会话状态存储，给 HTTP 路由装上独立的登录与功能权限检查。[认证与 HTTP 授权](guides/authentication.md)
- 接入邮箱、手机、图片、二维码验证码，以及需要二次认证的业务方法。[验证码与 MFA](guides/captcha-and-mfa.md)
- 将当前用户已有的功能权限和具体业务对象的读写授权用于命令、查询及批量操作。[功能权限与对象访问](guides/authorization.md)
- 查 Maven 坐标、自动配置的前置 Bean、属性名和默认值。[模块参考](reference/modules.md)

创建新服务与组合 Wind 项目见 Middleware 的[快速开始](https://github.com/fengwuxp/wind-middleware/blob/main/docs/getting-started/quickstart.md)和[项目分工](https://github.com/fengwuxp/wind-middleware/blob/main/docs/reference/wind-projects.md)。认证模块与 Spring Boot Starter 的依赖组合、密钥、状态存储和宿主过滤链接线，统一从本 Wiki 的[接入已有服务](getting-started/existing-service.md)开始。
