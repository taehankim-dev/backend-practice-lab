package com.dev.lab.db;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 락 없이 조회 -> 감소 -> 트랜잭션 커밋 시 UPDATE.
 * 두 트랜잭션이 같은 행을 커밋 전에 동시에 읽으면, 나중에 커밋하는 트랜잭션이
 * 자신이 읽은(오래된) 값 기준으로 그대로 덮어써 앞선 트랜잭션의 감소분을 유실시킬 수 있다.
 */
@Service
public class NoLockStockService {

    private final ProductStockRepository productStockRepository;

    public NoLockStockService(ProductStockRepository productStockRepository) {
        this.productStockRepository = productStockRepository;
    }

    @Transactional
    public void decrease(Long id, Long amount) {
        ProductStock stock = productStockRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("재고를 찾을 수 없습니다: " + id));
        stock.decrease(amount);
    }
}
