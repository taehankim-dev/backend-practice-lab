package com.dev.lab.db;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * SELECT ... FOR UPDATE로 행을 잠근 채 감소시킨다.
 * 락을 먼저 잡은 트랜잭션이 커밋(또는 롤백)할 때까지 나머지 트랜잭션은 조회 자체가 대기하므로,
 * 애플리케이션 코드에서 재시도를 구현할 필요가 없다 — 순서가 DB 레벨에서 강제로 직렬화된다.
 */
@Service
public class PessimisticLockStockService {

    private final ProductStockRepository productStockRepository;

    public PessimisticLockStockService(ProductStockRepository productStockRepository) {
        this.productStockRepository = productStockRepository;
    }

    @Transactional
    public void decrease(Long id, Long amount) {
        ProductStock stock = productStockRepository.findByIdWithPessimisticLock(id)
                .orElseThrow(() -> new IllegalArgumentException("재고를 찾을 수 없습니다: " + id));
        stock.decrease(amount);
    }
}
