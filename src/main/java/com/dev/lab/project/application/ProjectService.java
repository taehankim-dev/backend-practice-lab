package com.dev.lab.project.application;

import org.springframework.stereotype.Service;

import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import com.dev.lab.project.domain.Project;
import com.dev.lab.project.domain.ProjectProblem;
import com.dev.lab.project.domain.ProjectRepository;
import com.dev.lab.project.domain.ProjectStack;
import com.dev.lab.project.application.dto.ProjectSaveRequest;
import com.dev.lab.project.infrastructure.S3MarkdownLoader;

@Slf4j
@Service
@RequiredArgsConstructor
@Transactional
public class ProjectService {
    private final ProjectRepository projectRepository;
    private final S3MarkdownLoader s3Loader;

    @Transactional
    public Long saveProject(ProjectSaveRequest request) {
        // 1. 엔티티 생성
        Project project = Project.builder()
                .title(request.title())
                .company(request.company())
                .period(request.period())
                .summary(request.summary())
                .build();

        // 2. 기술 스택 연관 관계 설정
        request.stacks().forEach(stackName -> {
            project.addStack(ProjectStack.builder().stackName(stackName).build());
        });

        // 3. 문제 해결 경험 연관 관계 설정
        request.problems().forEach(p -> project.addProblem(ProjectProblem.builder()
                .title(p.title())
                .cause(p.cause())
                .solution(p.solution())
                .result(p.result())
                .build()));

        // 4. 저장
        projectRepository.save(project);
        return project.getId();
    }

    public String getResumeContent(String fileName) {
        // 확장자 체크나 보안 필터링 등을 여기서 수행할 수 있습니다.
        if (!fileName.endsWith(".md")) {
            throw new IllegalArgumentException("마크다운 파일만 읽을 수 있습니다.");
        }

        return s3Loader.loadMarkdown(fileName);
    }
}
