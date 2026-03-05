package com.dev.lab.board.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.dev.lab.board.domain.Post;

public class MemoryPostRepositoryTest {

    private final MemoryPostRepository repository = new MemoryPostRepository();

    @Test
    void save_Success() {
        // Given
        Post post = new Post(null, "제목", "본문", "작성자", null, null);

        // When
        Post saved = repository.save(post);

        // Then
        assertThat(saved.id()).isNotNull();
        assertThat(repository.findById(saved.id())).isPresent();
    }

    @Test
    void findAll_Success() {
        // Given
        repository.save(new Post(null, "제목1", "내용1", "작성자1", null, null));
        repository.save(new Post(null, "제목2", "내용2", "작성자2", null, null));

        // When
        int size = repository.findAll().size();

        // Then
        assertThat(size).isEqualTo(2);
    }

    @Test
    void findById_Fail_NotFound() {
        // When
        var result = repository.findById(999L);

        // Then
        assertThat(result).isEmpty();
    }
}
