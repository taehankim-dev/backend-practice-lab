package com.dev.lab.concurrent;

import java.util.HashMap;
import java.util.Map;

/**
 * HashMap은 스레드 안전을 보장하지 않는다.
 * increment()의 get -> put이 원자적이지 않아, 두 스레드가 같은 값을 읽고 각자 +1 해서 덮어쓰면 하나의 증가분이 유실된다.
 * (여러 스레드가 동시에 새 키를 put해 내부 리사이즈가 겹치면 데이터 유실을 넘어 무한 루프/예외로도 이어질 수 있다.)
 */
public class UnsafeWordCounter {

    private final Map<String, Integer> counts = new HashMap<>();

    public void put(String key) {
        counts.put(key, 0);
    }

    public void increment(String key) {
        int current = counts.get(key);
        counts.put(key, current + 1);
    }

    public int get(String key) {
        return counts.get(key);
    }
}
