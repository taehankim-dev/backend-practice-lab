package com.dev.lab.db;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface ProductStockRepository extends JpaRepository<ProductStock, Long> {

    // SELECT ... FOR UPDATE — 이 행을 잠근 트랜잭션이 끝날 때까지 다른 트랜잭션의 동일 행 조회(FOR UPDATE)를 대기시킨다.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from ProductStock p where p.id = :id")
    Optional<ProductStock> findByIdWithPessimisticLock(@Param("id") Long id);
}
