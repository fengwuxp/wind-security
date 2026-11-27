# Wind Security 开发者指南

## 从一次访问理解组件如何协作

| 请求经过的环节 | Security 能提供什么 | 应用需要决定什么 |
| --- | --- | --- |
| 建立身份 | JWT 编解码以及访问令牌、刷新令牌的签发、校验、撤销 | 如何校验登录凭证，用哪个服务端标识代表主体，如何恢复当前有效权限 |
| 确认验证码或额外因子 | 验证码生成、存储和校验；MFA 按用户、场景和设备检查认证状态 | 邮件与短信的投递渠道、场景允许哪些因子、有效状态的存储与期限 |
| 检查动作 | 以当前 Spring Security 认证中的角色或 authority 作判断；按请求加载所需权限 | 管理角色及权限分配，确定哪个操作需要哪项权限，配置公开与受保护路由 |
| 检查对象和执行 | 通过类型与 ID 判断单个已存在资源的读写许可，以及一批目标是否全部获准 | 由 IAM 解析当前有效授予，由资源域核验对象事实；列表在取数前过滤，更新在业务事务中处理 |

服务端恢复了身份之后，只有受保护场景才需要额外因子。一次 MFA 成功可以按场景暂存，功能与数据检查仍使用本次访问的有效授权。

## 按开发任务阅读

- 为已有的 Spring Boot Servlet 应用选依赖，并完成从签发到撤销的首次接线。[接入已有服务](getting-started/existing-service.md)
- 配置 RSA、令牌期限、设备分区和会话状态存储，给 HTTP 路由装上独立的登录与功能权限检查。[认证与 HTTP 授权](guides/authentication.md)
- 接入邮箱、手机、图片、二维码验证码，以及需要二次认证的业务方法。[验证码与 MFA](guides/captcha-and-mfa.md)
- 将当前用户已有的功能权限和具体业务对象的读写授权用于命令、查询及批量操作。[功能权限与对象访问](guides/authorization.md)
- 查 Maven 坐标、自动配置的前置 Bean、属性名和默认值。[模块参考](reference/modules.md)

语雀的框架介绍说明三个项目的起点。Quick Start 的 Spring Security 小节列出了认证模块与 Spring Boot Starter 的依赖组合；本指南补充当前分支对应的密钥、状态存储和宿主过滤链接线。[框架介绍](https://www.yuque.com/suiyuerufeng-akjad/wind/uo9kf5s1277vi3cg) · [功能索引](https://www.yuque.com/suiyuerufeng-akjad/wind/frg18n25vz07swqu) · [Quick Start](https://www.yuque.com/suiyuerufeng-akjad/wind/wua5a6g571qpmk9m)
