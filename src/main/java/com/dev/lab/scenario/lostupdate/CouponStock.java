package com.dev.lab.scenario.lostupdate;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;

// @Version 없는 엔티티 — 이 시나리오의 초점은 낙관적 락이 아니라 Lost Update 자체의 재현/해결이다.
@Entity
public class CouponStock {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private int remaining;

    protected CouponStock() {
    }

    public CouponStock(int remaining) {
        this.remaining = remaining;
    }

    public boolean hasRemaining() {
        return remaining > 0;
    }

    public void decrease() {
        remaining--;
    }

    public Long getId() {
        return id;
    }

    public int getRemaining() {
        return remaining;
    }
}
