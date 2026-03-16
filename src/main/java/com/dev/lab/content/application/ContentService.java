package com.dev.lab.content.application;

import org.springframework.stereotype.Service;

import com.dev.lab.content.domain.ContentRepository;
import com.dev.lab.content.exception.ContentNotFoundException;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class ContentService {

    private final ContentRepository contentRepository;

    public String findContentByPath(String path) {
        // 유효성 검증
        if (path == null || path.isBlank()) {
            throw new IllegalArgumentException("컨텐츠 경로는 비어있을 수 없습니다.");
        }

        // 데이터 조회
        String content = contentRepository.getFileContent(path);

        // 데이터가 없을 경우
        if (content == null || content.isBlank()) {
            throw new ContentNotFoundException("컨텐츠를 찾을 수 없습니다: " + path);
        }

        return content;
    }
}
