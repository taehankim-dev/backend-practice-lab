package com.dev.lab.content.domain;

public interface ContentRepository {
    // 파일 경로
    String getFileContent(String filePath);
}
