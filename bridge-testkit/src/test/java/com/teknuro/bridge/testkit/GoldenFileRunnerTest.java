package com.teknuro.bridge.testkit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** SPEC §10: XML compared after C14N, JSON structurally; a mismatch fails with a diff and rewrites nothing. */
class GoldenFileRunnerTest {

    @TempDir
    Path root;

    @Test
    void xmlMatchesAfterC14nIgnoringDeclarationAndComments() throws Exception {
        Files.writeString(root.resolve("a.xml"), "<?xml version=\"1.0\"?>\n<!-- note -->\n<p:A xmlns:p=\"urn:x\" b=\"2\" a=\"1\"><p:v>1</p:v></p:A>\n");

        new GoldenFileRunner(root, false).assertXml("a.xml", "<p:A xmlns:p=\"urn:x\" a=\"1\" b=\"2\"><p:v>1</p:v></p:A>");
    }

    @Test
    void xmlMismatchFailsWithDiffAndLeavesTheFileAlone() throws Exception {
        Path golden = Files.writeString(root.resolve("a.xml"), "<A><v>1</v></A>");

        assertThatThrownBy(() -> new GoldenFileRunner(root, false).assertXml("a.xml", "<A><v>2</v></A>"))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("a.xml")
                .hasMessageContaining("- <A><v>1</v></A>")
                .hasMessageContaining("+ <A><v>2</v></A>");
        assertThat(Files.readString(golden)).isEqualTo("<A><v>1</v></A>");
    }

    @Test
    void jsonMatchesStructurally() throws Exception {
        Files.writeString(root.resolve("a.json"), "{\n  \"b\": [1, 2],\n  \"a\": \"x\"\n}\n");

        new GoldenFileRunner(root, false).assertJson("a.json", "{\"a\":\"x\",\"b\":[1,2]}");
    }

    @Test
    void jsonMismatchFailsWithDiffAndLeavesTheFileAlone() throws Exception {
        Path golden = Files.writeString(root.resolve("a.json"), "{\"a\":\"x\"}");

        assertThatThrownBy(() -> new GoldenFileRunner(root, false).assertJson("a.json", "{\"a\":\"y\"}"))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("a.json")
                .hasMessageContaining("-   \"a\" : \"x\"")
                .hasMessageContaining("+   \"a\" : \"y\"");
        assertThat(Files.readString(golden)).isEqualTo("{\"a\":\"x\"}");
    }

    @Test
    void updateModeRewritesTheGoldenFile() throws Exception {
        Path golden = Files.writeString(root.resolve("a.json"), "{\"a\":\"x\"}");

        new GoldenFileRunner(root, true).assertJson("a.json", "{\"a\":\"y\"}");

        assertThat(Files.readString(golden)).contains("\"y\"");
    }

    @Test
    void updateModeIsRefusedInCi() throws Exception {
        Path golden = Files.writeString(root.resolve("a.json"), "{\"a\":\"x\"}");

        assertThatThrownBy(() -> new GoldenFileRunner(root, true, true)).isInstanceOf(IllegalStateException.class).hasMessageContaining("CI");
        assertThat(Files.readString(golden)).contains("\"x\"");
    }
}
