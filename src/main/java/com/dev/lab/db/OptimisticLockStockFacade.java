package com.dev.lab.db;

import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Component;

// 버전 충돌(ObjectOptimisticLockingFailureException) 시 최신 상태를 다시 읽어 재시도한다.
@Component
public class OptimisticLockStockFacade {

    private static final int MAX_RETRY = 200;

    private final OptimisticLockStockService optimisticLockStockService;

    public OptimisticLockStockFacade(OptimisticLockStockService optimisticLockStockService) {
        this.optimisticLockStockService = optimisticLockStockService;
    }

    public void decreaseWithRetry(Long id, Long amount) {
        for (int attempt = 1; attempt <= MAX_RETRY; attempt++) {
            try {
                optimisticLockStockService.decrease(id, amount);
                return;
            } catch (ObjectOptimisticLockingFailureException e) {
                // 충돌 -> 다음 시도에서 최신 버전을 다시 조회
            }
        }
        throw new IllegalStateException("최대 재시도 횟수를 초과했습니다.");
    }
}
