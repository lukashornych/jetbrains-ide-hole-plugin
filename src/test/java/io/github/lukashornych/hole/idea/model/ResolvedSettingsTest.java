package io.github.lukashornych.hole.idea.model;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Reading the document of `hole settings resolve`: Hole's defaults for missing keys, both mount forms, and values of
 * an unexpected type skipped.
 */
class ResolvedSettingsTest {

    @Test
    void emptyDocumentGivesHolesDefaults() {
        final ResolvedSettings settings = parse("{}");
        assertEquals(Map.of(), settings.includes());
        assertEquals(Map.of(), settings.libraries());
        assertEquals(Map.of(), settings.environment());
        assertEquals(List.of(), settings.agentArgs("claude"));
        assertFalse(settings.dockerByDefault());
        assertEquals(List.of(), settings.networkAllow());
        assertEquals(List.of(), settings.networkHostGatewayDomains());
    }

    @Test
    void readsBothMountFormsAndTheOtherKeys() {
        final ResolvedSettings settings = parse("""
            {
              "$schema": "https://example.invalid/hole/settings.schema.json",
              "agents": {"claude": {"args": ["--model", "opus"]}},
              "container": {"docker": true},
              "environment": {"API_TOKEN": "$API_TOKEN", "CLAUDE_CONFIG_DIR": "~/.claude-work"},
              "files": {"include": {"~/.claude": "~/.claude", "~/.codex": {"path": "~/.codex", "docker": true}}},
              "libraries": {"../lib": "../lib", "/opt/shared": {"path": "/shared", "readwrite": true}},
              "network": {"allow": ["registry.example.com:443"], "hostGatewayDomains": ["host.example.test"]}
            }
            """);
        assertEquals(Map.of("~/.claude", "~/.claude", "~/.codex", "~/.codex"), settings.includes());
        assertEquals(Map.of("../lib", "../lib", "/opt/shared", "/shared"), settings.libraries());
        assertEquals(List.of(new ResolvedSettings.LibraryEntry("../lib", "../lib", false),
            new ResolvedSettings.LibraryEntry("/opt/shared", "/shared", true)), settings.libraryEntries());
        assertEquals("~/.claude-work", settings.environment().get("CLAUDE_CONFIG_DIR"));
        assertEquals(List.of("--model", "opus"), settings.agentArgs("claude"));
        assertEquals(List.of(), settings.agentArgs("codex"));
        assertTrue(settings.dockerByDefault());
        assertEquals(List.of("registry.example.com:443"), settings.networkAllow());
        assertEquals(List.of("host.example.test"), settings.networkHostGatewayDomains());
    }

    @Test
    void valuesOfAnUnexpectedTypeAreSkipped() {
        final ResolvedSettings settings = parse("""
            {"files": {"include": {"~/a": 1, "~/b": {"docker": true}, "~/c": "~/c"}}, "libraries": [],
             "environment": {"A": 1, "B": "b"}, "agents": {"claude": {"args": "--model"}},
             "container": {"docker": "yes"}, "network": {"allow": ["a.example.com", 3]}}
            """);
        assertEquals(Map.of("~/c", "~/c"), settings.includes());
        assertEquals(Map.of(), settings.libraries());
        assertEquals(Map.of("B", "b"), settings.environment());
        assertEquals(List.of(), settings.agentArgs("claude"));
        assertFalse(settings.dockerByDefault());
        assertEquals(List.of("a.example.com"), settings.networkAllow());
    }

    @Test
    void toStringHoldsNoContent() {
        final ResolvedSettings settings = parse("{\"environment\": {\"API_TOKEN\": \"secret-value\"}}");
        assertFalse(settings.toString().contains("secret-value"));
        assertFalse(settings.toString().contains("API_TOKEN"));
    }

    private static ResolvedSettings parse(String json) {
        return new ResolvedSettings(JsonParser.parseString(json).getAsJsonObject());
    }
}
