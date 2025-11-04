package com.echo.service;

import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.api.errors.GitAPIException;
import org.eclipse.jgit.diff.DiffEntry;
import org.eclipse.jgit.diff.DiffFormatter;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.ObjectReader;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.revwalk.RevWalk;
import org.eclipse.jgit.util.io.DisabledOutputStream;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Slf4j
@Service
public class GitService {
    
    @Value("${git.temp-dir}")
    private String tempDir;
    
    @Value("${git.timeout:30000}")
    private int timeout;
    
    /**
     * 处理代码仓库
     */
    public RepositoryInfo processRepository(String repoUrl, String commitHash) {
        try {
            log.info("Processing repository: {}, commit: {}", repoUrl, commitHash);
            
            // 1. 克隆或更新仓库
            File localRepo = cloneOrUpdateRepository(repoUrl);
            
            // 2. 获取变更文件内容
            Map<String, String> changedFiles = getChangedFilesContent(localRepo, commitHash);
            
            // 3. 返回仓库信息
            RepositoryInfo info = new RepositoryInfo();
            info.setRepoUrl(repoUrl);
            info.setCommitHash(commitHash);
            info.setLocalPath(localRepo.getAbsolutePath());
            info.setChangedFiles(changedFiles);
            info.setFileCount(changedFiles.size());
            
            log.info("Successfully processed repository: {} files changed", changedFiles.size());
            return info;
            
        } catch (Exception e) {
            log.error("Failed to process repository: {}", repoUrl, e);
            throw new RuntimeException("Git operation failed: " + e.getMessage(), e);
        }
    }
    
    /**
     * 克隆或更新代码仓库
     */
    private File cloneOrUpdateRepository(String repoUrl) throws GitAPIException, IOException {
        String repoName = extractRepoName(repoUrl);
        File localRepo = new File(tempDir, repoName);
        
        // 确保临时目录存在
        Files.createDirectories(Path.of(tempDir));
        
        if (localRepo.exists() && new File(localRepo, ".git").exists()) {
            log.info("Updating existing repository: {}", localRepo.getAbsolutePath());
            try (Git git = Git.open(localRepo)) {
                git.pull()
                   .setTimeout(timeout)
                   .call();
            }
        } else {
            log.info("Cloning new repository: {} to {}", repoUrl, localRepo.getAbsolutePath());
            Git.cloneRepository()
               .setURI(repoUrl)
               .setDirectory(localRepo)
               .setTimeout(timeout)
               .setCloneAllBranches(false)
               .call()
               .close();
        }
        
        return localRepo;
    }
    
    /**
     * 获取指定提交的变更文件内容
     */
    private Map<String, String> getChangedFilesContent(File repository, String commitHash) 
            throws IOException, GitAPIException {
        
        Map<String, String> fileContents = new HashMap<>();
        
        try (Git git = Git.open(repository)) {
            Repository repo = git.getRepository();
            ObjectId commitId = repo.resolve(commitHash);
            
            if (commitId == null) {
                throw new IllegalArgumentException("Commit not found: " + commitHash);
            }
            
            try (RevWalk walk = new RevWalk(repo)) {
                RevCommit commit = walk.parseCommit(commitId);
                
                if (commit.getParentCount() == 0) {
                    log.info("First commit in repository, reading initial files");
                    readInitialFiles(repo, commit, fileContents);
                } else {
                    RevCommit parent = walk.parseCommit(commit.getParent(0).getId());
                    readChangedFiles(repo, parent, commit, fileContents);
                }
            }
        }
        
        return fileContents;
    }
    
    private void readInitialFiles(Repository repo, RevCommit commit, 
                                Map<String, String> fileContents) throws IOException {
        // 简化处理：在实际项目中应该递归遍历所有文件
        log.info("Reading initial commit files");
        // 这里可以添加具体实现
    }
    
    private void readChangedFiles(Repository repo, RevCommit oldCommit, RevCommit newCommit,
                                Map<String, String> fileContents) throws IOException {
        
        try (DiffFormatter diffFormatter = new DiffFormatter(DisabledOutputStream.INSTANCE)) {
            diffFormatter.setRepository(repo);
            
            List<DiffEntry> diffs = diffFormatter.scan(oldCommit.getTree(), newCommit.getTree());
            
            for (DiffEntry diff : diffs) {
                String filePath = diff.getNewPath();
                if (!"/dev/null".equals(filePath) && !filePath.isEmpty()) {
                    try {
                        ObjectId objectId = diff.getNewId().toObjectId();
                        if (!objectId.equals(ObjectId.zeroId())) {
                            String content = getFileContent(repo, objectId);
                            fileContents.put(filePath, content);
                            log.debug("Read file: {}", filePath);
                        }
                    } catch (Exception e) {
                        log.warn("Failed to read file: {}", filePath, e);
                    }
                }
            }
        }
    }
    
    private String getFileContent(Repository repo, ObjectId objectId) throws IOException {
        try (ObjectReader reader = repo.newObjectReader()) {
            byte[] contentBytes = reader.open(objectId).getBytes();
            return new String(contentBytes, StandardCharsets.UTF_8);
        }
    }
    
    private String extractRepoName(String repoUrl) {
        String[] parts = repoUrl.split("/");
        String repoWithGit = parts[parts.length - 1];
        return repoWithGit.replace(".git", "");
    }
    
    /**
     * 清理临时目录
     */
    public void cleanup() {
        try {
            Path tempPath = Path.of(tempDir);
            if (Files.exists(tempPath)) {
                // 在实际项目中应该实现安全的目录清理
                log.info("Temporary directory cleanup would happen here");
            }
        } catch (Exception e) {
            log.warn("Cleanup failed", e);
        }
    }
    
    @Data
    public static class RepositoryInfo {
        private String repoUrl;
        private String commitHash;
        private String localPath;
        private Map<String, String> changedFiles;
        private int fileCount;
    }
}