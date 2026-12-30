package com.example.recursiveagent.tool;

import com.example.recursiveagent.config.AgentProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class WorkspaceFileToolsTest {

    @TempDir
    Path tempDir;

    private WorkspaceFileTools tools;

    @BeforeEach
    void setUp() {
        AgentProperties props = new AgentProperties();
        props.getWorkspace().setRoot(tempDir.toString());
        props.getWorkspace().setMaxFileBytes(4096);
        props.getWorkspace().setMaxSearchResults(10);
        tools = new WorkspaceFileTools(props);
    }

    @Test
    void writesReadsListsAndSearchesFilesInsideWorkspace() {
        assertThat(tools.writeWorkspaceFile("notes/report.md", "Revenue grew 18% in Q4.\nTotal: 2039"))
                .contains("Wrote");
        assertThat(tools.listWorkspaceFiles("notes")).isEqualTo("notes/report.md");
        assertThat(tools.readWorkspaceFile("notes/report.md")).contains("Revenue grew 18%");
        assertThat(tools.searchWorkspaceFiles("total: 2039")).contains("notes/report.md:2:");
    }

    @Test
    void blocksPathTraversalAndAbsolutePaths() {
        assertThat(tools.readWorkspaceFile("../outside.txt")).startsWith("Error:");
        assertThat(tools.writeWorkspaceFile("../../escape.txt", "nope")).startsWith("Error:");
        assertThat(tools.listWorkspaceFiles("..")).startsWith("Error:");
        String absolute = tempDir.resolve("abs.txt").toAbsolutePath().toString();
        assertThat(tools.readWorkspaceFile(absolute)).startsWith("Error:");
    }

    @Test
    void enforcesMaxFileSize() {
        String oversized = "a".repeat(5000);
        assertThat(tools.writeWorkspaceFile("big.txt", oversized)).startsWith("Error:");
    }
}
