package com.dev.lab.db;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 이 메서드 안에서 재시도 루프를 돌면 같은 빈 안에서의 self-invocation이 되어 @Transactional 프록시를 우회하고,
 * 실패한 트랜잭션이 롤백되지 않은 채로 재시도하게 된다. 그래서 재시도는 별도 빈인 OptimisticLockStockFacade에서
 * 이 서비스를 매번 새 트랜잭션으로 호출하는 방식으로 분리했다.
 */
@Service
public class OptimisticLockStockService {

    private final OptimisticProductStockRepository optimisticProductStockRepository;

    public OptimisticLockStockService(OptimisticProductStockRepository optimisticProductStockRepository) {
        this.optimisticProductStockRepository = optimisticProductStockRepository;
    }

    @Transactional
    public void decrease(Long id, Long amount) {
        OptimisticProductStock stock = optimisticProductStockRepository.findByIdWithOptimisticLock(id)
                .orElseThrow(() -> new IllegalArgumentException("재고를 찾을 수 없습니다: " + id));
        stock.decrease(amount);
    }
}
