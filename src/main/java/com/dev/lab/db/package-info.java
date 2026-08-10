/**
 * 2단계 실습 — 실제 PostgreSQL을 사용한 DB 레벨 동시성 제어(비관적 락 SELECT ... FOR UPDATE, 낙관적 락 @Version).
 * com.dev.lab.optimistic가 메모리 객체로 낙관적 락의 원리를 흉내낸 것이었다면,
 * 이 패키지는 실제 트랜잭션/커넥션 경계를 넘나드는 진짜 DB 락을 다룬다.
 */
package com.dev.lab.db;
