package com.dev.lab.board.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PostTest {

    @Test
    @DisplayName("게시글 객체가 정상적으로 생성되어야 한다.")
    void createPost_Success() {
        // Given
        Long id = 1L;
        String title = "테스트 제목";
        String content = "테스트 본문";
        String author = "테스트";

        // When
        Post post = new Post(id, title, content, author, LocalDateTime.now(), null);

        // Then
        assertThat(post.id()).isEqualTo(id);
        assertThat(post.title()).isEqualTo(title);
        assertThat(post.content()).isEqualTo(content);
        assertThat(post.author()).isEqualTo(author);
    }

    @Test
    @DisplayName("제목이 비어있으면 생성 시 예외가 발생한다.")
    void createPost_Fail_EmptyTitle() {
        assertThatThrownBy(() -> new Post(1L, "", "내용", "작성자", null, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("제목은 필수 사항입니다.");
    }
}
