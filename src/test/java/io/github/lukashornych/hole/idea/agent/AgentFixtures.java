package io.github.lukashornych.hole.idea.agent;

import org.jetbrains.annotations.NotNull;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;

/**
 * Copies the anonymised session fixtures of `src/test/resources/agent-sessions/`, with the placeholder project path
 * `/home/user/project` replaced by a real temporary project.
 */
final class AgentFixtures {

    static final String PLACEHOLDER = "/home/user/project";

    private AgentFixtures() {
    }

    /**
     * Copies a fixture to {@code target}, sets its modification time and returns it.
     */
    @NotNull
    static Path copy(@NotNull String resource, @NotNull Path target, @NotNull Path project, @NotNull Instant modified) throws IOException {
        final String content;
        try (InputStream in = AgentFixtures.class.getResourceAsStream("/agent-sessions/" + resource)) {
            if (in == null) {
                throw new IllegalStateException("missing fixture " + resource);
            }
            content = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        Files.createDirectories(target.getParent());
        Files.writeString(target, content.replace(PLACEHOLDER, project.toString()));
        Files.setLastModifiedTime(target, FileTime.from(modified));
        return target;
    }
}
