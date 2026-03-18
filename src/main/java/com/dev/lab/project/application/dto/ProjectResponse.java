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
        LocalDateTime createdAt) {
    public static ProjectResponse from(Project project) {
        return new ProjectResponse(
                project.getId(),
                project.getTitle(),
                project.getSummary(),
                project.getStacks().stream().map(ProjectStack::getStackName).toList(),
                project.getCreatedAt());
    }
}
