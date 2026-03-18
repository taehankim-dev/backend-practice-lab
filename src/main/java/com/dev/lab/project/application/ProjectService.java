package com.dev.lab.project.application;

import java.util.List;

import org.springframework.stereotype.Service;

import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;

import com.dev.lab.project.domain.Project;
import com.dev.lab.project.domain.ProjectProblem;
import com.dev.lab.project.domain.ProjectRepository;
import com.dev.lab.project.domain.ProjectStack;
import com.dev.lab.project.application.dto.ProjectResponse;
import com.dev.lab.project.application.dto.ProjectSaveRequest;

@Service
@RequiredArgsConstructor
@Transactional
public class ProjectService {
    private final ProjectRepository projectRepository;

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

    public List<ProjectResponse> getProjectList() {
        return projectRepository.findAll().stream()
                .map(ProjectResponse::from)
                .toList();
    }
}
