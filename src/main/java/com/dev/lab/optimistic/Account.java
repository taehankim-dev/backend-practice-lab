package com.dev.lab.optimistic;

// DB 없이 낙관적 락을 실습하기 위한 메모리 도메인 객체. version은 이 객체가 몇 번 갱신됐는지를 나타낸다.
public class Account {

    private long balance;
    private int version;

    public Account(long balance) {
        this.balance = balance;
        this.version = 0;
    }

    public long getBalance() {
        return balance;
    }

    public int getVersion() {
        return version;
    }

    public void setBalance(long balance) {
        this.balance = balance;
    }

    public void incrementVersion() {
        this.version++;
    }
}
