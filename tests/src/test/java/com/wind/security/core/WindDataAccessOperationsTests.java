package com.wind.security.core;

import org.jspecify.annotations.NonNull;
import org.junit.jupiter.api.Test;

import java.io.Serializable;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 使用单资源权限事实替身，验证真实默认方法的批量判断行为。
 */
class WindDataAccessOperationsTests {

    private static final String RESOURCE_TYPE = "WORK_ORDER:TICKET";

    private final IllegalStateException sourceFailure = new IllegalStateException("权限来源暂不可用");

    private final WindDataAccessOperations operations = new StoredAccessOperations(
            Map.of(RESOURCE_TYPE, Set.of(101L, "external-A")),
            Map.of(RESOURCE_TYPE, Set.of(101L, "write-only")), sourceFailure);

    @Test
    void testCanReadAllWithReadableResources() {
        assertTrue(operations.canReadAll(List.of(101L, "external-A"), RESOURCE_TYPE));
    }

    @Test
    void testCanReadAllWithDeniedResource() {
        assertFalse(operations.canReadAll(List.of(101L, 999L), RESOURCE_TYPE));
    }

    @Test
    void testCanReadAllKeepsResourceType() {
        assertFalse(operations.canReadAll(List.of(101L), "IAM:USER"));
    }

    @Test
    void testCanReadAllStopsBeforeLaterSourceFailure() {
        assertFalse(operations.canReadAll(List.of(999L, "unavailable"), RESOURCE_TYPE));
    }

    @Test
    void testCanReadAllPropagatesSourceFailure() {
        IllegalStateException actual = assertThrows(IllegalStateException.class,
                () -> operations.canReadAll(List.of(101L, "unavailable"), RESOURCE_TYPE));
        assertSame(sourceFailure, actual);
    }

    @Test
    void testCanReadAllWithEmptyCollection() {
        assertTrue(operations.canReadAll(List.of(), RESOURCE_TYPE));
    }

    @Test
    void testCanWriteAllUsesWritePermissionForEveryResource() {
        assertTrue(operations.canWriteAll(List.of(101L, "write-only"), RESOURCE_TYPE));
        assertFalse(operations.canWriteAll(List.of(101L, "external-A"), RESOURCE_TYPE));
        assertFalse(operations.canWriteAll(List.of(101L), "IAM:USER"));
    }

    @Test
    void testCanWriteAllStopsOnDenialAndPropagatesEncounteredFailure() {
        assertFalse(operations.canWriteAll(List.of("external-A", "unavailable"), RESOURCE_TYPE));
        assertSame(sourceFailure, assertThrows(IllegalStateException.class,
                () -> operations.canWriteAll(List.of(101L, "unavailable"), RESOURCE_TYPE)));
    }

    @Test
    void testCanWriteAllWithEmptyCollection() {
        assertTrue(operations.canWriteAll(List.of(), RESOURCE_TYPE));
    }

    private static final class StoredAccessOperations implements WindDataAccessOperations {

        private final Map<String, Set<Serializable>> readableIds;

        private final Map<String, Set<Serializable>> writableIds;

        private final IllegalStateException sourceFailure;

        private StoredAccessOperations(Map<String, Set<Serializable>> readableIds,
                                       Map<String, Set<Serializable>> writableIds, IllegalStateException sourceFailure) {
            this.readableIds = readableIds;
            this.writableIds = writableIds;
            this.sourceFailure = sourceFailure;
        }

        @Override
        public boolean canRead(@NonNull Serializable resourceId, @NonNull String resourceType) {
            if ("unavailable".equals(resourceId)) {
                throw sourceFailure;
            }
            return readableIds.getOrDefault(resourceType, Set.of()).contains(resourceId);
        }

        @Override
        public boolean canWrite(@NonNull Serializable resourceId, @NonNull String resourceType) {
            if ("unavailable".equals(resourceId)) {
                throw sourceFailure;
            }
            return writableIds.getOrDefault(resourceType, Set.of()).contains(resourceId);
        }

        @Override
        public boolean canReadWrite(@NonNull Serializable resourceId, @NonNull String resourceType) {
            return canRead(resourceId, resourceType) && canWrite(resourceId, resourceType);
        }
    }
}
