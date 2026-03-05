package com.dev.lab.board.infrastructure;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

import org.springframework.stereotype.Repository;

import com.dev.lab.board.domain.Post;
import com.dev.lab.board.domain.PostRepository;

@Repository
public class MemoryPostRepository implements PostRepository {
    private final Map<Long, Post> store = new ConcurrentHashMap<>();
    private final AtomicLong sequence = new AtomicLong(0L);

    @Override
    public Post save(Post post) {
        Long id = (post.id() == null) ? sequence.incrementAndGet() : post.id();
        Post savedPost = new Post(
                id,
                post.title(),
                post.content(),
                post.author(),
                post.createdAt(),
                post.updatedAt());
        store.put(id, savedPost);
        return savedPost;
    }

    @Override
    public Optional<Post> findById(Long id) {
        return Optional.ofNullable(store.get(id));
    }

    @Override
    public List<Post> findAll() {
        return new ArrayList<>(store.values());
    }

    @Override
    public void deletedById(Long id) {
        store.remove(id);
    }
}
