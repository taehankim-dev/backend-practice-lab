package com.dev.lab.concurrent;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

// merge()는 같은 키에 대한 read-modify-write를 키 단위로 원자적으로 처리해, 별도 락 없이도 값이 유실되지 않는다.
public class SafeWordCounter {

    private final Map<String, Integer> counts = new ConcurrentHashMap<>();

    public void put(String key) {
        counts.put(key, 0);
    }

    public void increment(String key) {
        counts.merge(key, 1, Integer::sum);
    }

    public int get(String key) {
        return counts.get(key);
    }
}
