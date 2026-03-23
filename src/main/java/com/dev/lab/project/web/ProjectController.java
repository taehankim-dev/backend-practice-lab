package com.dev.lab.project.web;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.dev.lab.common.ApiResponse;
import com.dev.lab.project.application.dto.ProjectSaveRequest;
import com.dev.lab.project.application.ProjectService;
import com.dev.lab.project.infrastructure.S3MarkdownLoader;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;

import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/v1/projects")
@RequiredArgsConstructor
public class ProjectController {

    private final ProjectService projectService;
    private final S3MarkdownLoader s3Loader;

    @PostMapping
    public ResponseEntity<ApiResponse<Long>> createProject(@RequestBody ProjectSaveRequest request) {
        Long projectId = projectService.saveProject(request);
        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(ApiResponse.success("프로젝트가 성공적으로 등록되었습니다.", projectId));
    }

    @GetMapping("/{fileName:.+}")
    public ResponseEntity<ApiResponse<String>> getProject(@PathVariable String fileName) {
        String content = s3Loader.loadMarkdown(fileName);
        return ResponseEntity
                .ok(ApiResponse.success(content));
    }
}
