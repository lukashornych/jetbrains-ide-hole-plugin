package io.github.lukashornych.hole.idea.agent;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Bounded reads of JSON-lines files the agents write (transcripts, rollouts, the hook's events). The files are
 * undocumented formats written by programs inside the sandbox: every read is limited in size, and a line that is not
 * a JSON object is skipped. Their content can hold secrets and is never logged.
 */
final class JsonLines {

    /** The longest line read whole; a longer one is skipped (a pasted prompt or Codex's instructions can be long). */
    static final int MAX_LINE = 4 * 1024 * 1024;

    private JsonLines() {
    }

    /**
     * Reads the lines that start within the first {@code budget} bytes, each up to {@link #MAX_LINE}, at most
     * {@code maxLines}; never more than {@code budget + MAX_LINE} bytes.
     */
    @NotNull
    static List<String> head(@NotNull Path file, int budget, int maxLines) throws IOException {
        final List<String> lines = new ArrayList<>();
        try (InputStream in = new BufferedInputStream(Files.newInputStream(file))) {
            final ByteArrayOutputStream line = new ByteArrayOutputStream();
            long consumed = 0;
            boolean tooLong = false;
            int read;
            while (lines.size() < maxLines && (read = in.read()) != -1) {
                consumed++;
                if (consumed > (long) budget + MAX_LINE) {
                    // a file without line breaks: nothing more is a line that started within the budget
                    return lines;
                }
                if (read == '\n') {
                    if (!tooLong) {
                        lines.add(line.toString(StandardCharsets.UTF_8));
                    }
                    line.reset();
                    tooLong = false;
                    if (consumed >= budget) {
                        return lines;
                    }
                    continue;
                }
                if (line.size() >= MAX_LINE) {
                    tooLong = true;
                    line.reset();
                }
                if (!tooLong) {
                    line.write(read);
                }
            }
            if (!tooLong && line.size() > 0 && lines.size() < maxLines) {
                lines.add(line.toString(StandardCharsets.UTF_8));
            }
        }
        return lines;
    }

    /**
     * Reads the complete lines of the last {@code budget} bytes; the cut first line is left out.
     */
    @NotNull
    static List<String> tail(@NotNull Path file, int budget) throws IOException {
        try (RandomAccessFile in = new RandomAccessFile(file.toFile(), "r")) {
            final long length = in.length();
            final long start = Math.max(0, length - budget);
            final byte[] bytes = new byte[(int) (length - start)];
            in.seek(start);
            in.readFully(bytes);
            final List<String> lines = new ArrayList<>(new String(bytes, StandardCharsets.UTF_8).lines().toList());
            if (start > 0 && !lines.isEmpty()) {
                lines.remove(0);
            }
            return lines;
        }
    }

    /**
     * Parses a line as a JSON object, {@code null} when it is none.
     */
    @Nullable
    static JsonObject object(@NotNull String line) {
        if (line.isBlank()) {
            return null;
        }
        try {
            final JsonElement element = JsonParser.parseString(line);
            return element != null && element.isJsonObject() ? element.getAsJsonObject() : null;
        } catch (JsonParseException | IllegalStateException e) {
            return null;
        }
    }

    /**
     * Returns the string member of an object, {@code null} when it is missing or not a string.
     */
    @Nullable
    static String string(@Nullable JsonObject object, @NotNull String member) {
        final JsonElement value = object == null ? null : object.get(member);
        return value instanceof JsonPrimitive primitive && primitive.isString() ? primitive.getAsString() : null;
    }

    /**
     * Returns the object member of an object, {@code null} when it is missing or not an object.
     */
    @Nullable
    static JsonObject child(@Nullable JsonObject object, @NotNull String member) {
        final JsonElement value = object == null ? null : object.get(member);
        return value != null && value.isJsonObject() ? value.getAsJsonObject() : null;
    }
}
