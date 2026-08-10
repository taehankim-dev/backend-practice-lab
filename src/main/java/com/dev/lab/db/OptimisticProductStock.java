package com.dev.lab.db;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Version;

// @Version 필드가 있는 엔티티 — ProductStock과 별도 테이블로 분리해, 낙관적 락 실습이 비관적 락/무락 실습과 서로 간섭하지 않게 한다.
@Entity
public class OptimisticProductStock {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long quantity;

    @Version
    private Long version;

    protected OptimisticProductStock() {
    }

    public OptimisticProductStock(Long quantity) {
        this.quantity = quantity;
    }

    public void decrease(Long amount) {
        if (this.quantity - amount < 0) {
            throw new IllegalStateException("재고가 부족합니다.");
        }
        this.quantity -= amount;
    }

    public Long getId() {
        return id;
    }

    public Long getQuantity() {
        return quantity;
    }

    public Long getVersion() {
        return version;
    }
}
