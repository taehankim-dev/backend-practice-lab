package com.dev.lab.db;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface OptimisticProductStockRepository extends JpaRepository<OptimisticProductStock, Long> {

    // 커밋 시점에 조회했던 버전과 현재 버전을 비교한다. @Version이 있으면 UPDATE 시 자동으로 검증되지만,
    // OPTIMISTIC 락 모드를 명시하면 이 엔티티가 이번 트랜잭션에서 수정되지 않아도 커밋 시점에 버전 변경 여부를 다시 확인한다.
    @Lock(LockModeType.OPTIMISTIC)
    @Query("select p from OptimisticProductStock p where p.id = :id")
    Optional<OptimisticProductStock> findByIdWithOptimisticLock(@Param("id") Long id);
}
