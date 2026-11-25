package com.wind.security.core;

import org.jspecify.annotations.NullMarked;

import java.io.Serializable;
import java.util.Collection;

/**
 * 当前操作主体对指定数据资源的访问判断。
 *
 * <p>调用方只提供资源标识和已登记的数据资源类型，身份、授权作用域及权限解析
 * 由实现从可信调用上下文取得。本接口只判断数据访问许可，不授予功能权限，
 * 不代替业务状态、事务条件或资金操作校验，也不代业务执行查询或写入。</p>
 *
 * <p>明确无权或目标不存在时返回 {@code false}。缺少可信身份、上下文或权限来源
 * 读取失败时，由实现抛出相应运行时异常，不能将故障作为允许或普通无权处理。
 * 调用方不得把返回值作为可长期复用的授权凭据。</p>
 *
 * <p>有限批量由业务用例在同一可信授权上下文中逐项判断，执行原子性和逐项回执
 * 仍归业务负责。列表、统计、分页和导出应在查询前应用数据范围，不能查出后逐行
 * 调用本接口补过滤。尚无标识的创建操作由原业务校验拟归属，不伪造资源标识。</p>
 *
 * @see WindSecurityAccessOperations
 */
@NullMarked
public interface WindDataAccessOperations {

    /**
     * 判断当前主体是否可以读取指定数据资源。
     *
     * @param resourceId 具体数据资源的稳定标识，不是业务对象或标识集合
     * @param resourceType 已登记的数据资源类型标识，非空白，不是表名或 Java 类名
     * @return 有读取权限时为 {@code true}，明确无权或资源不存在时为 {@code false}
     * @throws IllegalArgumentException 资源标识或类型不符合实现已登记的契约
     */
    boolean canRead(Serializable resourceId, String resourceType);

    /**
     * 判断当前主体是否可以读取集合中的全部数据资源。
     *
     * <p>按集合迭代顺序委托 {@link #canRead(Serializable, String)}，首个不可读项即返回
     * {@code false}；实际检查到的异常原样传播，后续元素不再检查，不修改传入集合。</p>
     *
     * <p>空集合返回 {@code true}，只表示没有待检查对象，不证明类型有效、上下文存在
     * 或拥有任何数据权限。业务需要非空目标时仍由原入口校验。本方法不冻结授权快照、
     * 不执行业务动作，也不保证批量执行原子性；上下文一致性由实现与调用入口保证。</p>
     *
     * @param resourceIds 同一数据资源类型的标识集合，集合与元素均非空引用
     * @param resourceType 已登记的数据资源类型标识，非空白
     * @return 全部可读或集合为空时为 {@code true}，任一目标不可读时为 {@code false}
     * @throws IllegalArgumentException 已检查的资源标识或类型不符合单资源判断契约
     */
    default boolean canReadAll(Collection<? extends Serializable> resourceIds, String resourceType) {
        for (Serializable resourceId : resourceIds) {
            if (!canRead(resourceId, resourceType)) {
                return false;
            }
        }
        return true;
    }

    /**
     * 判断当前主体是否可以写入指定数据资源。
     *
     * @param resourceId 具体数据资源的稳定标识，不是业务对象或标识集合
     * @param resourceType 已登记的数据资源类型标识，非空白，不是表名或 Java 类名
     * @return 有写入权限时为 {@code true}，明确无权或资源不存在时为 {@code false}
     * @throws IllegalArgumentException 资源标识或类型不符合实现已登记的契约
     */
    boolean canWrite(Serializable resourceId, String resourceType);

    /**
     * 判断当前主体是否可以写入集合中的每一个资源。按迭代顺序调用
     * {@link #canWrite(Serializable, String)}，遇到首个不可写目标即返回 false。
     * 已检查目标的异常原样传播。写入时的事务和授权时效由业务入口保证。
     *
     * @param resourceIds 同一数据资源类型的标识集合，集合与元素均非空引用
     * @param resourceType 已登记的数据资源类型标识
     * @return 全部可写时为 true。空集合直接返回 true，不检查类型或当前身份
     */
    default boolean canWriteAll(Collection<? extends Serializable> resourceIds, String resourceType) {
        for (Serializable resourceId : resourceIds) {
            if (!canWrite(resourceId, resourceType)) {
                return false;
            }
        }
        return true;
    }

    /**
     * 判断当前主体是否同时具有指定数据资源的读取和写入权限。
     *
     * <p>读取与写入基于同一主体、作用域及授权依据判断，两项必须同时满足。</p>
     *
     * @param resourceId 具体数据资源的稳定标识，不是业务对象或标识集合
     * @param resourceType 已登记的数据资源类型标识，非空白，不是表名或 Java 类名
     * @return 同时可读且可写时为 {@code true}，明确缺少任一权限或资源不存在时为 {@code false}
     * @throws IllegalArgumentException 资源标识或类型不符合实现已登记的契约
     */
    boolean canReadWrite(Serializable resourceId, String resourceType);
}
