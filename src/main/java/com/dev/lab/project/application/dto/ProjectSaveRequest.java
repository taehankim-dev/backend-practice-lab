package com.dev.lab.project.application.dto;

import jakarta.validation.constraints.NotBlank;

import java.util.List;

public record ProjectSaveRequest(
        @NotBlank String title,
        String company,
        String period,
        String summary,
        List<String> stacks,
        List<ProblemRequest> problems) {
    public record ProblemRequest(
            String title,
            String cause,
            String solution,
            String result) {
    }
}
