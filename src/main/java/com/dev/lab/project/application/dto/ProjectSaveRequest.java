package com.dev.lab.project.application.dto;

import jakarta.validation.constraints.NotBlank;

import java.util.List;

public record ProjectSaveRequest(
        @NotBlank(message = "프로젝트 제목은 필수입니다.") String title,
        String company,
        String period,
        @NotBlank(message = "프로젝트 개요는 필수입니다.") String summary,
        List<String> stacks,
        List<ProblemRequest> problems) {
    public record ProblemRequest(
            String title,
            String cause,
            String solution,
            String result) {
    }
}
