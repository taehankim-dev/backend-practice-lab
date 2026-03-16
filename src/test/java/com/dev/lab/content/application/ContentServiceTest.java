package com.dev.lab.content.application;

import com.dev.lab.content.domain.ContentRepository;
import com.dev.lab.content.exception.ContentNotFoundException;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ContentServiceTest {

    @Mock
    private ContentRepository contentRepository;

    @InjectMocks
    private ContentService contentService;

    @Test
    @DisplayName("정상적인 경로로 조회 시 Markdown 내용을 반환한다")
    void findContent_Success() {
        // Given
        String path = "career/resume.md";
        String mockMd = "# Resume Content";
        given(contentRepository.getFileContent(path)).willReturn(mockMd);

        // When
        String result = contentService.findContentByPath(path);

        // Then
        assertThat(result).isEqualTo(mockMd);
        verify(contentRepository, times(1)).getFileContent(path);
    }

    @Test
    @DisplayName("경로가 비어있으면 IllegalArgumentException이 발생한다")
    void findContent_Fail_EmptyPath() {
        assertThatThrownBy(() -> contentService.findContentByPath(""))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("비어있을 수 없습니다");
    }

    @Test
    @DisplayName("콘텐츠가 존재하지 않으면 ContentNotFoundException이 발생한다")
    void findContent_Fail_NotFound() {
        // Given
        String path = "invalid/path.md";
        given(contentRepository.getFileContent(path)).willReturn(null);

        // When & Then
        assertThatThrownBy(() -> contentService.findContentByPath(path))
                .isInstanceOf(ContentNotFoundException.class)
                .hasMessageContaining("찾을 수 없습니다");
    }

}
