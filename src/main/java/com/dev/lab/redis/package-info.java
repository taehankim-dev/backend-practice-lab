/**
 * 2단계 실습 — Redis를 중재자로 쓰는 분산 락(redis.lock)과 TTL 기반 캐싱(redis.cache).
 * 1단계(lock/concurrent/optimistic)는 단일 JVM 메모리 안에서의 동시성 문제였다면,
 * 이 패키지는 여러 서버 인스턴스가 하나의 외부 저장소(Redis)를 공유할 때의 동시성 문제를 다룬다.
 */
package com.dev.lab.redis;
