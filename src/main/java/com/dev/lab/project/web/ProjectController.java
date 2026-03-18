package com.dev.lab.project.web;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.dev.lab.common.ApiResponse;
import com.dev.lab.project.application.dto.ProjectSaveRequest;
import com.dev.lab.project.application.dto.ProjectResponse;
import com.dev.lab.project.application.ProjectService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;

import lombok.RequiredArgsConstructor;
import java.util.List;

@RestController
@RequestMapping("/api/v1/projects")
@RequiredArgsConstructor
public class ProjectController {

    private final ProjectService projectService;

    @PostMapping
    public ResponseEntity<ApiResponse<Long>> createProject(@RequestBody ProjectSaveRequest request) {
        Long projectId = projectService.saveProject(request);
        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(ApiResponse.success("프로젝트가 성공적으로 등록되었습니다.", projectId));
    }

    @GetMapping
    public ResponseEntity<ApiResponse<List<ProjectResponse>>> getProjects() {
        List<ProjectResponse> projects = projectService.getProjectList();
        return ResponseEntity
                .ok(ApiResponse.success(projects));
    }
}
