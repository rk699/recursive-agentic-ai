package com.example.recursiveagent.tool;

import com.example.recursiveagent.config.AgentProperties;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

@Component
public class WorkspaceFileTools {

    private final Path rootDir;
    private final int maxFileBytes;
    private final int maxSearchResults;

    public WorkspaceFileTools(AgentProperties properties) {
        AgentProperties.Workspace cfg = properties.getWorkspace();
        this.rootDir = Path.of(cfg.getRoot()).toAbsolutePath().normalize();
        this.maxFileBytes = cfg.getMaxFileBytes();
        this.maxSearchResults = cfg.getMaxSearchResults();
        try {
            Files.createDirectories(this.rootDir);
        } catch (IOException e) {
            throw new IllegalStateException("Failed to initialize workspace root: " + this.rootDir, e);
        }
    }

    /**
     * Lists files and subdirectories within a relative folder inside the sandboxed workspace root (max 200 entries).
     * Used by the agent to discover existing workspace artifacts before reading, updating, or verifying files.
     */
    @Tool(name = "listWorkspaceFiles",
            description = "List files and directories inside the sandboxed workspace directory. Pass '.' or empty string for the root.")
    public String listWorkspaceFiles(
            @ToolParam(description = "Relative directory path inside the workspace, e.g. '.' or 'notes'", required = false)
            String relativeDir) {
        try {
            Path target = resolveSafe(relativeDir == null || relativeDir.isBlank() ? "." : relativeDir);
            if (!Files.exists(target)) {
                return "Error: directory does not exist: " + relativeDir;
            }
            if (!Files.isDirectory(target)) {
                return "Error: path is not a directory: " + relativeDir;
            }
            List<String> entries = new ArrayList<>();
            try (Stream<Path> stream = Files.list(target)) {
                stream.sorted().limit(200).forEach(p -> {
                    String rel = rootDir.relativize(p).toString().replace('\\', '/');
                    entries.add(Files.isDirectory(p) ? rel + "/" : rel);
                });
            }
            return entries.isEmpty() ? "(empty directory)" : String.join("\n", entries);
        } catch (SecurityException | IllegalArgumentException e) {
            return "Error: " + e.getMessage();
        } catch (IOException e) {
            return "Error listing directory: " + e.getMessage();
        }
    }

    /**
     * Reads a UTF-8 text file inside the sandboxed workspace after rejecting symlink escapes and oversized files.
     * Used by the agent to inspect file contents and confirm written outputs before completing a task.
     */
    @Tool(name = "readWorkspaceFile",
            description = "Read a UTF-8 text file from the sandboxed workspace directory.")
    public String readWorkspaceFile(
            @ToolParam(description = "Relative path of the file inside the workspace, e.g. 'report.md'")
            String relativePath) {
        try {
            Path target = resolveSafe(relativePath);
            if (!Files.exists(target) || !Files.isRegularFile(target)) {
                return "Error: file does not exist: " + relativePath;
            }
            rejectSymlinkEscape(target);
            long size = Files.size(target);
            if (size > maxFileBytes) {
                return "Error: file exceeds max allowed size (" + maxFileBytes + " bytes): " + size + " bytes";
            }
            return Files.readString(target, StandardCharsets.UTF_8);
        } catch (SecurityException | IllegalArgumentException e) {
            return "Error: " + e.getMessage();
        } catch (IOException e) {
            return "Error reading file: " + e.getMessage();
        }
    }

    /**
     * Creates or overwrites a UTF-8 text file inside the sandboxed workspace, creating parent directories safely.
     * Used by the agent to persist reports, summaries, code, or intermediate artifacts requested by the user.
     */
    @Tool(name = "writeWorkspaceFile",
            description = "Create or overwrite a UTF-8 text file inside the sandboxed workspace directory.")
    public String writeWorkspaceFile(
            @ToolParam(description = "Relative path of the file inside the workspace, e.g. 'notes/summary.md'")
            String relativePath,
            @ToolParam(description = "UTF-8 text content to write")
            String content) {
        try {
            if (content == null) {
                return "Error: content must not be null";
            }
            byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
            if (bytes.length > maxFileBytes) {
                return "Error: content exceeds max allowed size (" + maxFileBytes + " bytes)";
            }
            Path target = resolveSafe(relativePath);
            if (target.equals(rootDir)) {
                return "Error: path must point to a file, not the workspace root";
            }
            if (target.getParent() != null) {
                Files.createDirectories(target.getParent());
                rejectSymlinkEscape(target.getParent());
            }
            if (Files.exists(target)) {
                rejectSymlinkEscape(target);
            }
            Files.write(target, bytes, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
            return "Wrote " + bytes.length + " bytes to " + rootDir.relativize(target).toString().replace('\\', '/');
        } catch (SecurityException | IllegalArgumentException e) {
            return "Error: " + e.getMessage();
        } catch (IOException e) {
            return "Error writing file: " + e.getMessage();
        }
    }

    /**
     * Recursively searches UTF-8 workspace files (up to depth 8) for a case-insensitive substring match.
     * Used by the agent to locate relevant lines across multiple files without loading every file into context.
     */
    @Tool(name = "searchWorkspaceFiles",
            description = "Search for a case-insensitive text query across UTF-8 files inside the sandboxed workspace.")
    public String searchWorkspaceFiles(
            @ToolParam(description = "Plain text substring to search for (case-insensitive)")
            String query) {
        if (query == null || query.isBlank()) {
            return "Error: query must not be blank";
        }
        String needle = query.toLowerCase();
        List<String> matches = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(rootDir, 8)) {
            for (Path path : walk.filter(Files::isRegularFile).toList()) {
                if (matches.size() >= maxSearchResults) {
                    break;
                }
                if (Files.isSymbolicLink(path)) {
                    continue;
                }
                long size = Files.size(path);
                if (size > maxFileBytes) {
                    continue;
                }
                List<String> lines = readLinesSafe(path);
                if (lines == null) {
                    continue;
                }
                String rel = rootDir.relativize(path).toString().replace('\\', '/');
                for (int i = 0; i < lines.size() && matches.size() < maxSearchResults; i++) {
                    String line = lines.get(i);
                    if (line.toLowerCase().contains(needle)) {
                        String snippet = line.length() > 180 ? line.substring(0, 180) + "..." : line;
                        matches.add(rel + ":" + (i + 1) + ": " + snippet);
                    }
                }
            }
            return matches.isEmpty() ? "No matches found for: " + query : String.join("\n", matches);
        } catch (IOException e) {
            return "Error searching workspace: " + e.getMessage();
        }
    }

    /** Returns the normalized absolute workspace root Path (package-private for tests and diagnostics). */
    Path getRootDir() {
        return rootDir;
    }

    /**
     * Normalizes a relative path against rootDir and rejects blank, absolute, or '../' traversal paths.
     * Used by every file tool as the primary security boundary preventing access outside the workspace jail.
     */
    Path resolveSafe(String relativePath) {
        if (relativePath == null || relativePath.isBlank()) {
            throw new IllegalArgumentException("path must not be blank");
        }
        Path candidate = Path.of(relativePath.trim());
        if (candidate.isAbsolute()) {
            throw new SecurityException("Absolute paths are not allowed outside the workspace");
        }
        Path resolved = rootDir.resolve(candidate).normalize();
        if (!resolved.startsWith(rootDir)) {
            throw new SecurityException("Path traversal outside workspace root is forbidden: " + relativePath);
        }
        return resolved;
    }

    /**
     * Resolves real filesystem paths and verifies the target does not escape rootDir via symbolic links.
     * Used before reading or writing existing files/directories to close symlink-based sandbox bypasses.
     */
    private void rejectSymlinkEscape(Path path) throws IOException {
        Path realRoot = rootDir.toRealPath();
        Path realPath = path.toRealPath();
        if (!realPath.startsWith(realRoot)) {
            throw new SecurityException("Symbolic link resolves outside workspace root");
        }
    }

    /**
     * Reads all UTF-8 lines of a file while returning null on unreadable/binary files so search continues gracefully.
     * Used by searchWorkspaceFiles to avoid aborting a whole search due to one non-UTF-8 file.
     */
    private List<String> readLinesSafe(Path path) {
        try {
            return Files.readAllLines(path, StandardCharsets.UTF_8);
        } catch (IOException ignored) {
            return null;
        }
    }
}
