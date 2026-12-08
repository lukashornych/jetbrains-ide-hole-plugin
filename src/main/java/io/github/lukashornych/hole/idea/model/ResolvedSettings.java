package io.github.lukashornych.hole.idea.model;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The merged settings `hole settings resolve` printed for an agent spec and a project. Values are exactly as written
 * in the files (`$VAR`, `~` and relative paths unresolved, see {@code HolePaths}), and only what the files say: the
 * accessors apply Hole's defaults for missing keys. Every accessor skips values of an unexpected type instead of
 * failing, so a newer Hole cannot break a start.
 *
 * <p>The document can hold literal secrets (`environment`, agent `args`): never log it. {@link #toString()} prints no
 * content.</p>
 */
public final class ResolvedSettings {

    private final JsonObject root;

    /**
     * @param root the JSON object Hole printed; copied
     */
    public ResolvedSettings(@NotNull JsonObject root) {
        this.root = Objects.requireNonNull(root, "root").deepCopy();
    }

    /**
     * Returns `files.include`: raw host path → raw container path, from both the string and the `{path, docker}` form.
     */
    @NotNull
    public Map<String, String> includes() {
        return mounts(object(object(this.root, "files"), "include"));
    }

    /**
     * Returns `libraries`: raw host path → raw container path, from both the string and the `{path, readwrite}` form.
     */
    @NotNull
    public Map<String, String> libraries() {
        return mounts(object(this.root, "libraries"));
    }

    /**
     * Returns the `libraries` entries with their mode, in the order of the document.
     */
    @NotNull
    public List<LibraryEntry> libraryEntries() {
        final JsonObject libraries = object(this.root, "libraries");
        final List<LibraryEntry> result = new ArrayList<>();
        if (libraries != null) {
            for (Map.Entry<String, JsonElement> entry : libraries.entrySet()) {
                final JsonElement value = entry.getValue();
                if (value != null && value.isJsonObject()) {
                    final String path = string(value.getAsJsonObject().get("path"));
                    final JsonElement readWrite = value.getAsJsonObject().get("readwrite");
                    if (path != null) {
                        result.add(new LibraryEntry(entry.getKey(), path,
                            readWrite instanceof JsonPrimitive primitive && primitive.isBoolean() && primitive.getAsBoolean()));
                    }
                } else if (string(value) != null) {
                    result.add(new LibraryEntry(entry.getKey(), string(value), false));
                }
            }
        }
        return List.copyOf(result);
    }

    /**
     * Returns `environment`: variable → raw value.
     */
    @NotNull
    public Map<String, String> environment() {
        final JsonObject environment = object(this.root, "environment");
        final Map<String, String> result = new LinkedHashMap<>();
        if (environment != null) {
            for (Map.Entry<String, JsonElement> entry : environment.entrySet()) {
                final String value = string(entry.getValue());
                if (value != null) {
                    result.put(entry.getKey(), value);
                }
            }
        }
        return Collections.unmodifiableMap(result);
    }

    /**
     * Returns `agents.<agent>.args`, empty when the key is missing.
     */
    @NotNull
    public List<String> agentArgs(@NotNull String agent) {
        return strings(object(object(this.root, "agents"), agent), "args");
    }

    /**
     * Returns `container.docker`: whether the Docker-in-Docker sidecar runs without `--with-docker`; {@code false}
     * when the key is missing.
     */
    public boolean dockerByDefault() {
        final JsonObject container = object(this.root, "container");
        final JsonElement docker = container == null ? null : container.get("docker");
        return docker instanceof JsonPrimitive primitive && primitive.isBoolean() && primitive.getAsBoolean();
    }

    /**
     * Returns `network.allow`, empty when the key is missing.
     */
    @NotNull
    public List<String> networkAllow() {
        return strings(object(this.root, "network"), "allow");
    }

    /**
     * Returns `network.hostGatewayDomains`, empty when the key is missing.
     */
    @NotNull
    public List<String> networkHostGatewayDomains() {
        return strings(object(this.root, "network"), "hostGatewayDomains");
    }

    @Override
    public String toString() {
        // the document may hold secrets
        return "ResolvedSettings[" + this.root.size() + " keys]";
    }

    /**
     * One `libraries` entry as written.
     *
     * @param hostPath  the key: the host path
     * @param mountPath the container path
     * @param readWrite mounted read-write
     */
    public record LibraryEntry(@NotNull String hostPath, @NotNull String mountPath, boolean readWrite) {
    }

    @NotNull
    private static Map<String, String> mounts(@Nullable JsonObject mounts) {
        final Map<String, String> result = new LinkedHashMap<>();
        if (mounts != null) {
            for (Map.Entry<String, JsonElement> entry : mounts.entrySet()) {
                final JsonElement value = entry.getValue();
                final String path = value != null && value.isJsonObject() ? string(value.getAsJsonObject().get("path")) : string(value);
                if (path != null) {
                    result.put(entry.getKey(), path);
                }
            }
        }
        return Collections.unmodifiableMap(result);
    }

    @Nullable
    private static JsonObject object(@Nullable JsonObject parent, @NotNull String key) {
        if (parent == null) {
            return null;
        }
        final JsonElement value = parent.get(key);
        return value != null && value.isJsonObject() ? value.getAsJsonObject() : null;
    }

    @NotNull
    private static List<String> strings(@Nullable JsonObject parent, @NotNull String key) {
        final JsonElement value = parent == null ? null : parent.get(key);
        if (!(value instanceof JsonArray array)) {
            return List.of();
        }
        final List<String> result = new ArrayList<>(array.size());
        for (JsonElement element : array) {
            final String text = string(element);
            if (text != null) {
                result.add(text);
            }
        }
        return List.copyOf(result);
    }

    @Nullable
    private static String string(@Nullable JsonElement value) {
        return value instanceof JsonPrimitive primitive && primitive.isString() ? primitive.getAsString() : null;
    }
}
