package com.dev.lab.project.domain;

import com.dev.lab.common.domain.BaseTimeEntity; // BaseTimeEntity 위치 확인 필요
import jakarta.persistence.*;
import lombok.*;

import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "projects")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@Builder
public class Project extends BaseTimeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String title;

    private String company;
    private String period;

    @Column(columnDefinition = "TEXT")
    private String summary;

    @Column(name = "s3_url", length = 512)
    private String s3Url;

    @Column(name = "thumbnail_url", length = 512)
    private String thumbnailUrl;

    private boolean isFeatured;

    // 조건 1: 1:N 관계 설정 (양방향)
    @Builder.Default
    @OneToMany(mappedBy = "project", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<ProjectStack> stacks = new ArrayList<>();

    @Builder.Default
    @OneToMany(mappedBy = "project", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<ProjectProblem> problems = new ArrayList<>();

    // 기술 스택 추가 메서드
    public void addStack(ProjectStack stack) {
        this.stacks.add(stack);
        stack.assignProject(this);
    }

    // 문제 해결 경험 추가 메서드
    public void addProblem(ProjectProblem problem) {
        this.problems.add(problem);
        problem.assignProject(this);
    }
}