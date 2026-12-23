# Wind Security

Wind Security 为 Spring 应用提供身份认证、会话令牌、验证码、多因子认证和访问控制组件。业务系统提供账号、角色授予和资源归属，并在请求和业务操作中接入对应的判断。

例如，客服修改一张工单时，指南中的 HTTP 过滤链先从令牌恢复客服身份，再检查修改工单的功能权限。请求通过后，若业务方法要求 MFA，应用在调用前检查该场景的认证状态。业务服务核验这张工单的写权限，在事务中确认工单状态并保存。登录、MFA 状态和数据授权有各自的期限与事实来源，角色撤销或工单转派都可能改变后续请求的结果。

- [开发者指南与请求流程](docs/README.md)
- [在现有 Spring Boot 服务中接入](docs/getting-started/existing-service.md)
- [JWT 与 HTTP 请求授权](docs/guides/authentication.md)
- [验证码与敏感操作的 MFA](docs/guides/captcha-and-mfa.md)
- [功能权限与对象访问](docs/guides/authorization.md)
- [模块、自动装配与配置默认值](docs/reference/modules.md)

本分支使用 JDK 25 和 Wind `4.1.0-SNAPSHOT`。通用 Web、请求验签和脱敏见 [Wind Middleware 开发者指南](https://github.com/fengwuxp/wind-middleware/blob/main/docs/README.md)，消息渠道、数据库字段加密和 MyBatis-Flex 查询隔离见 [Wind Integration 开发者指南](https://github.com/fengwuxp/wind-integration/blob/main/docs/README.md)。
