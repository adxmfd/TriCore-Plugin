package com.tricore.util;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class DotEnvTest {

    private Path write(Path dir, String content) throws IOException {
        Path f = dir.resolve(".env");
        Files.writeString(f, content);
        return f;
    }

    @Test
    void parsesKeysCommentsBlanksAndExport(@TempDir Path dir) throws IOException {
        Path f = write(dir, """
                # a comment
                DISCORD_BOT_TOKEN=abc123

                export OTHER=value
                """);
        Map<String, String> env = DotEnv.parse(f);
        assertEquals("abc123", env.get("DISCORD_BOT_TOKEN"));
        assertEquals("value", env.get("OTHER"));
    }

    @Test
    void stripsMatchingQuotesButKeepsInnerEquals(@TempDir Path dir) throws IOException {
        Path f = write(dir, """
                A="quoted value"
                B='single'
                C=has=equals=inside
                """);
        assertEquals("quoted value", DotEnv.get(f, "A"));
        assertEquals("single", DotEnv.get(f, "B"));
        assertEquals("has=equals=inside", DotEnv.get(f, "C"));
    }

    @Test
    void getReturnsNullForMissingBlankOrAbsentFile(@TempDir Path dir) throws IOException {
        Path f = write(dir, "EMPTY=\nSET=x\n");
        assertNull(DotEnv.get(f, "EMPTY"));   // blank -> null
        assertNull(DotEnv.get(f, "NOPE"));    // missing key
        assertEquals("x", DotEnv.get(f, "SET"));
        assertNull(DotEnv.get(dir.resolve("nofile.env"), "SET")); // absent file
    }
}
