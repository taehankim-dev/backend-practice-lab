package com.dev.lab.project.infrastructure;

import java.nio.charset.StandardCharsets;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import software.amazon.awssdk.core.exception.SdkException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;

@Slf4j
@Component
@RequiredArgsConstructor
public class S3MarkdownLoader {

    private final S3Client s3Client;

    @Value("${spring.cloud.aws.s3.bucket}")
    private String bucket;

    public String loadMarkdown(String fileName) {
        try {
            System.out.println("🚨 [DEBUG] 현재 버킷 이름: " + bucket);

            GetObjectRequest getObjectRequest = GetObjectRequest.builder()
                    .bucket(bucket)
                    .key("markdowns/" + fileName)
                    .build();

            ResponseBytes<GetObjectResponse> objectBytes = s3Client.getObjectAsBytes(getObjectRequest);
            return new String(objectBytes.asByteArray(), StandardCharsets.UTF_8);
        } catch (SdkException e) {
            System.err.println("🚨 [ERROR] S3 작업 중 진짜 에러 발생!");
            e.printStackTrace(); // 에러의 전체 경로를 콘솔에 강제로 출력합니다.
            throw new RuntimeException("S3 파일 읽기 실패: " + fileName);
        }
    }
}
