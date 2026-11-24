package com.wind.security.authentication;

import org.jspecify.annotations.NonNull;

import java.util.function.Function;

/**
 * 用于自定义场景下的用户 token key 生成
 *
 * @author wuxp
 * @date 2026-11-19 10:57
 **/
public interface AuthenticationTokenKeyGenerator extends Function<WindAuthenticationToken, String> {


    /**
     * 基于上下文生成
     *
     * @param userId 用户ID
     * @return token Key
     */
    @NonNull
    default String applyContext(@NonNull String userId) {
        return userId;
    }
}
