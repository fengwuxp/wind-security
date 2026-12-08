# 功能权限与对象访问

业务接口通常要回答两个问题：当前主体能执行这个动作吗？这个动作可以作用于哪些数据？例如导出一份报表需要导出功能权限，报表行还应限定在调用者可读的数据范围内。角色提供一组可复用的权限，业务资源的归属、状态及数据读写规则由对应系统维护。

## 功能和角色从哪里来

应用在恢复认证时，把本次身份和作用域下有效的角色与权限装入 Spring Security 的 `Authentication`。`WindSecurityAccessOperations` 提供 `hasAuthority`、`hasRole` 和相应的任一匹配操作。默认的 Spring 实现读取当前安全上下文；`hasRole("EDITOR")` 按默认前缀匹配 `ROLE_EDITOR`，`hasAuthority("document:edit")` 匹配完整权限标识。

角色和权限目录可以使用 `WindRbacRole`、`WindRbacPermission` 表达。应用的 IAM 服务维护角色分配、启用状态和有效期，按当前身份提供有效权限。多团队使用同一账号时，应按本次选定且已经核验的团队装载角色，并在切换身份或撤权后更新结果。请求需要哪些功能权限由 `WebRequestAuthorityLoader` 提供。[Servlet 过滤链接线](authentication.md#将-http-请求接入功能权限判断)

## 单个业务对象的写入

业务域为每种受控资源定义稳定类型编码和主键。宿主实现 `WindDataAccessOperations`，在调用时取得可信主体、作用域和适用的读写授权，并按真实对象判定。下面是业务入口中的权限检查片段，`DOC` 和 `document:edit` 是示例应用登记的标识。

```java
import com.wind.security.core.WindDataAccessOperations;
import com.wind.security.core.WindSecurityAccessOperations;
import org.springframework.security.access.AccessDeniedException;

record DocumentAccess(WindSecurityAccessOperations functions, WindDataAccessOperations data) {
    void requireEdit(long id) {
        if (!functions.hasAuthority("document:edit") || !data.canWrite(id, "DOC")) {
            throw new AccessDeniedException("缺少文档编辑权限");
        }
    }
}
```

业务命令在产生副作用前执行检查，并在事务内约束对象的当前状态、归属和并发条件。若使用 Spring 方法安全，宿主启用 `@EnableMethodSecurity`，通过 `@PreAuthorize` 在方法执行前校验动作或目标。采用 `hasPermission` 表达式时，需要由宿主装配 `PermissionEvaluator`，把目标类型、ID 和调用意图映射到对应的数据判断。只读详情还可通过 `@PostAuthorize` 判断可信返回对象能否交付。[Spring 方法安全](https://docs.spring.io/spring-security/reference/servlet/authorization/method-security.html)

### 判断结果与批量操作

| 业务需要 | 调用与约定 |
| --- | --- |
| 查询一条已有记录 | `canRead(id, type)` 判断该目标的读取许可 |
| 修改一条已有记录 | `canWrite(id, type)` 判断写入许可；流程本身要求兼具读写权限时用 `canReadWrite(id, type)` |
| 指定 ID 的整批操作 | `canReadAll(ids, type)` 和 `canWriteAll(ids, type)` 按集合顺序逐条调用单对象方法，在首个拒绝处返回 false；已检查目标发生的异常原样传播 |
| 尚未产生主键的创建操作 | 业务根据服务端确认的拟归属和创建条件决定是否允许创建 |

单对象无权或目标不存在时，接口返回 `false`。缺少必要身份或授权来源故障时，宿主实现应传递异常。两个默认批量方法对空集合直接返回 `true`；要求至少一个目标的命令需自行校验。业务用例决定整批事务与逐项回执，并在执行时保证授权与写入条件一致。[对象数据权限契约](../../core/src/main/java/com/wind/security/core/WindDataAccessOperations.java)

## 列表、统计和导出

这类操作的目标集合由查询产生。宿主在执行原 Mapper 前取得当前主体对此资源类型的可读范围，与原查询及租户、工作空间等硬边界一起生效。这样分页、总数、聚合和导出使用同一读取范围。显式 ID 集合的默认批量判断适用于调用前已经知道目标的用例。

Wind Security 提供对象访问的判断接口；使用 MyBatis-Flex 的应用可在 Wind Integration 的 `mybatis-flex-extends` 中接入查询隔离，具体接线见[数据权限查询隔离](https://github.com/fengwuxp/wind-integration/blob/main/docs/guides/data-isolation.md#数据权限查询隔离)。规则的来源、授权组合和对象归属由宿主及业务域解释。
