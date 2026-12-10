package com.dev.lab.scenario.deadlock;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;

// 미리 제공되는 도메인. @Version 없이 둔다 — 이 시나리오는 비관적 락이 이미 걸려 있다는 전제에서
// "락을 어떤 순서로 잡느냐"만 다룬다.
@Entity
public class Account {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private long balance;

    protected Account() {
    }

    public Account(long balance) {
        this.balance = balance;
    }

    public void withdraw(long amount) {
        if (balance < amount) {
            throw new IllegalStateException("잔액 부족: balance=" + balance + ", amount=" + amount);
        }
        balance -= amount;
    }

    public void deposit(long amount) {
        balance += amount;
    }

    public Long getId() {
        return id;
    }

    public long getBalance() {
        return balance;
    }
}
