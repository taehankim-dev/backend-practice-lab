package com.dev.lab.project.application;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;

import com.dev.lab.project.domain.Project;
import com.dev.lab.project.domain.ProjectRepository;
import com.dev.lab.project.application.dto.ProjectSaveRequest;

import org.mockito.InjectMocks;
import org.mockito.Mock;
import static org.mockito.BDDMockito.*;
import static org.assertj.core.api.Assertions.*;

import java.util.List;

@ExtendWith(MockitoExtension.class)
class ProjectServiceTest {

    @InjectMocks
    private ProjectService projectService;

    @Mock
    private ProjectRepository projectRepository;

    @Test
    @DisplayName("프로젝트 등록 시 데이터가 정상적으로 저장소에 전달된다.")
    void saveProject_Success() {
        // given
        ProjectSaveRequest request = new ProjectSaveRequest(
                "제목", "회사", "기간", "요약", List.of("Spring"), List.of());

        Project mockProject = Project.builder().id(1L).build();

        given(projectRepository.save(any(Project.class))).willReturn(mockProject);

        // when
        Long savedId = projectService.saveProject(request);

        // then
        assertThat(savedId).isEqualTo(1L);
        verify(projectRepository, times(1)).save(any(Project.class));
    }
}
