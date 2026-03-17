package com.dev.lab.project.domain;

import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.test.context.ActiveProfiles;
import org.junit.jupiter.api.DisplayName;
import org.springframework.beans.factory.annotation.Autowired;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;
import com.dev.lab.common.config.JpaConfig;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest
@ActiveProfiles("test") // application-test.yml을 읽어옵니다.
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.ANY) // H2 임베디드 DB 사용
@Import(JpaConfig.class)
class ProjectRepositoryTest {

    @Autowired
    private ProjectRepository projectRepository;

    @Test
    @DisplayName("프로젝트 저장 시 기술 스택과 문제 해결 경험이 함께 저장된다.")
    void saveProjectFullTest() {
        // given
        Project project = Project.builder()
                .title("테스트 프로젝트")
                .company("테스트 회사")
                .isFeatured(true)
                .build();

        // 기술 스택 추가
        ProjectStack stack = ProjectStack.builder()
                .project(project)
                .stackName("Java")
                .build();
        project.getStacks().add(stack);

        // 문제 해결 경험 추가
        ProjectProblem problem = ProjectProblem.builder()
                .project(project)
                .title("API 응답 지연")
                .solution("비동기 처리 도입")
                .build();
        project.getProblems().add(problem);

        // when
        Project savedProject = projectRepository.save(project);

        // then
        assertThat(savedProject.getId()).isNotNull();
        assertThat(savedProject.getStacks()).hasSize(1);
        assertThat(savedProject.getProblems()).hasSize(1);
        assertThat(savedProject.getCreatedAt()).isNotNull();
    }
}
