package com.dev.lab.board.domain;

import java.time.LocalDateTime;

public record Post(
        Long id,
        String title,
        String content,
        String author,
        LocalDateTime createdAt,
        LocalDateTime updatedAt) {
    public Post {
        if (title == null || title.isBlank()) {
            throw new IllegalArgumentException("제목은 필수 사항입니다.");
        }

        if (author == null || author.isBlank()) {
            throw new IllegalArgumentException("작성자는 필수 사항입니다.");
        }

        if (createdAt == null) {
            createdAt = LocalDateTime.now();
        }

        if (updatedAt == null) {
            updatedAt = createdAt;
        }
    }
}