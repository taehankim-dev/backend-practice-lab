package com.dev.lab.db;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;

// @Version이 없는 엔티티 — 락 미적용/비관적 락 실습 전용. 낙관적 락 비교는 OptimisticProductStock에서 별도로 다룬다.
@Entity
public class ProductStock {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long quantity;

    protected ProductStock() {
    }

    public ProductStock(Long quantity) {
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
}
