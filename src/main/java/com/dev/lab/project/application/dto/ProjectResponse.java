package com.dev.lab.project.application.dto;

import java.time.LocalDateTime;
import java.util.List;

import com.dev.lab.project.domain.Project;
import com.dev.lab.project.domain.ProjectStack;

public record ProjectResponse(
        Long id,
        String title,
        String summary,
        List<String> stacks,
        String markdownContent,
        LocalDateTime createdAt) {

    /** S3에서 불러온 markdown 내용 없이 생성 (목록 조회 등에서 사용) */
    public static ProjectResponse from(Project project) {
        return new ProjectResponse(
                project.getId(),
                project.getTitle(),
                project.getSummary(),
                project.getStacks().stream().map(ProjectStack::getStackName).toList(),
                null,
                project.getCreatedAt());
    }

    /** S3에서 불러온 markdown 내용을 포함하여 생성 */
    public static ProjectResponse from(Project project, String markdownContent) {
        return new ProjectResponse(
                project.getId(),
                project.getTitle(),
                project.getSummary(),
                project.getStacks().stream().map(ProjectStack::getStackName).toList(),
                markdownContent,
                project.getCreatedAt());
    }
}
