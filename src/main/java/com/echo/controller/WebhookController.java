package com.echo.controller;

import com.echo.model.ApiResponse;
import com.echo.model.WebhookEvent;
import com.echo.service.GitService;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.security.MessageDigest;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

@Slf4j
@RestController
@RequestMapping("/webhook")
public class WebhookController {

    @Resource
    private GitService gitService;
    @Value("${webhook.secret}")
    private String webhookSecret;
    
    /**
     * GitHub Webhook 端点
     */
    @PostMapping("/github")
    public ResponseEntity<String> handleGitHubWebhook(
            @RequestBody String rawPayload,  // 先用String接收原始数据
            @RequestHeader("X-GitHub-Event") String eventType,
            @RequestHeader(value = "X-Hub-Signature-256", required = false) String signature) {

        log.info("Received GitHub webhook event: {}", eventType);

        // 验证签名
        if (!validateWebhookSignature(signature, rawPayload)) {
            log.warn("Invalid webhook signature");
            return ResponseEntity.status(401).body("Invalid signature");
        }

        try {
            // 解析JSON
            ObjectMapper objectMapper = new ObjectMapper();
            WebhookEvent payload = objectMapper.readValue(rawPayload, WebhookEvent.class);

            // 继续原有验证
            if (!"push".equals(eventType)) {
                return ResponseEntity.ok("Ignored non-push event: " + eventType);
            }

            if (!isTargetBranch(payload.getRef())) {
                return ResponseEntity.ok("Ignored non-target branch: " + payload.getRef());
            }

            // 异步处理
            CompletableFuture.runAsync(() -> processWebhookEvent(payload));

            return ResponseEntity.accepted().body("Webhook received and processing");

        } catch (Exception e) {
            log.error("Failed to process webhook", e);
            return ResponseEntity.badRequest().body("Error: " + e.getMessage());
        }
    }

    private boolean validateWebhookSignature(String signature, String payload) {
        // 开发环境跳过验证（如果secret是默认值）
        if ("your-generated-secret-here".equals(webhookSecret)) {
            log.warn("Using default secret, skipping validation");
            return true;
        }

        if (signature == null || webhookSecret == null) {
            log.warn("Signature or secret is null");
            return false;
        }

        try {
            String algorithm = "HmacSHA256";
            Mac mac = Mac.getInstance(algorithm);
            SecretKeySpec secretKeySpec = new SecretKeySpec(webhookSecret.getBytes(), algorithm);
            mac.init(secretKeySpec);

            byte[] signatureBytes = mac.doFinal(payload.getBytes());
            String expectedSignature = "sha256=" + bytesToHex(signatureBytes);

            return MessageDigest.isEqual(
                    expectedSignature.getBytes(),
                    signature.getBytes()
            );
        } catch (Exception e) {
            log.error("Signature validation failed", e);
            return false;
        }
    }

    private String bytesToHex(byte[] bytes) {
        StringBuilder result = new StringBuilder();
        for (byte b : bytes) {
            result.append(String.format("%02x", b));
        }
        return result.toString();
    }
    
    /**
     * GitLab Webhook 端点
     */
    @PostMapping("/gitlab")
    public ResponseEntity<ApiResponse<String>> handleGitLabWebhook(
            @RequestBody WebhookEvent payload,
            @RequestHeader("X-Gitlab-Event") String eventType,
            @RequestHeader(value = "X-Gitlab-Token", required = false) String token) {
        
        log.info("Received GitLab webhook event: {}", eventType);
        
        if (!"Push Hook".equals(eventType)) {
            return ResponseEntity.ok(ApiResponse.error("Ignored non-push event: " + eventType));
        }
        
        if (!isTargetBranch(payload.getRef())) {
            return ResponseEntity.ok(ApiResponse.error("Ignored non-target branch: " + payload.getRef()));
        }
        
        // 异步处理
        CompletableFuture.runAsync(() -> processWebhookEvent(payload));
        
        return ResponseEntity.accepted()
                .body(ApiResponse.success("Webhook accepted and processing started"));
    }
    
    /**
     * 健康检查端点
     */
    @GetMapping("/health")
    public ResponseEntity<ApiResponse<String>> healthCheck() {
        return ResponseEntity.ok(ApiResponse.success("Service is healthy"));
    }
    
    /**
     * 处理webhook事件
     */
    private void processWebhookEvent(WebhookEvent payload) {
        try {
            String repoUrl = payload.getRepository().getCloneUrl();
            String commitHash = payload.getAfter();
            String repoName = payload.getRepository().getFullName();

            log.info("Processing webhook for repository: {}, commit: {}", repoName, commitHash);

            // 处理Git仓库
            GitService.RepositoryInfo repoInfo = gitService.processRepository(repoUrl, commitHash);

            log.info("Successfully processed webhook: {} files changed in {}",
                    repoInfo.getFileCount(), repoName);

            // 添加这里：打印具体的变更文件信息
            Map<String, String> changedFiles = repoInfo.getChangedFiles();
            if (changedFiles != null && !changedFiles.isEmpty()) {
                log.info("=== Detailed File Changes ===");
                for (Map.Entry<String, String> entry : changedFiles.entrySet()) {
                    String filePath = entry.getKey();
                    String content = entry.getValue();
                    log.info("File: {} (Size: {} characters)", filePath, content.length());

                    // 可选：显示文件内容的前100个字符作为预览
                    if (!content.isEmpty()) {
                        String preview = content.length() > 100 ?
                                content.substring(0, 100) + "..." : content;
                        log.debug("Content preview: {}", preview.replace("\n", "\\n"));
                    }
                }
                log.info("=== End of File Changes ===");
            } else {
                log.info("No file changes detected or changed files map is empty");
            }

            // 这里可以添加后续处理逻辑：
            // 1. 调用AI生成文档
            // 2. 上传到飞书
            // 3. 发送通知等

        } catch (Exception e) {
            log.error("Failed to process webhook event", e);
        }
    }
    
    private boolean isTargetBranch(String ref) {
        return ref != null && (ref.endsWith("/master") || ref.endsWith("/main"));
    }
}