package io.hyperraft.runtime.architecture;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks that the owning Package Map names the actual acyclic Gradle graph.
 *
 * <p>The test reads declarations rather than mirroring a second expected
 * dependency list. A source or design change must update the owning map and
 * pass the same direction check in the normal Gradle build.
 */
final class ModuleGraphArchitectureTest {
    private static final Pattern PROJECT = Pattern.compile(
            "project\\(\":(hyperraft-[a-z-]+)\"\\)");
    private static final Pattern MODULE = Pattern.compile("^\\| `(hyperraft-[a-z-]+)` \\| (.*) \\|$");
    private static final Pattern NAME = Pattern.compile("`(hyperraft-[a-z-]+)`");

    /**
     * Compares the documented direct edges with the normal Gradle graph and
     * rejects cycles and forbidden Core or Control Plane dependencies.
     */
    @Test
    void packageMapMatchesDirectGradleEdgesWithoutCycles() throws IOException {
        Path root = repositoryRoot();
        Map<String, Set<String>> declared = packageMap(root);
        Map<String, Set<String>> actual = gradleProjects(root);
        assertEquals(actual, declared, "canonical Package Map differs from Gradle projects");
        assertEquals(Set.of(), actual.get("hyperraft-core"), "Core must remain JDK-only");
        assertFalse(actual.get("hyperraft-control-plane").contains("hyperraft-runtime"));
        Set<String> visited = new HashSet<>();
        for (String module : actual.keySet()) {
            visit(module, actual, visited, new HashSet<>());
        }
    }

    /**
     * Reads the Package Map's canonical direct-dependency table.
     */
    private static Map<String, Set<String>> packageMap(Path root) throws IOException {
        String markdown = Files.readString(root.resolve(
                "docs/04-Module-Architecture/13-Package-Map.md"));
        String[] sections = markdown.split("## Direct project dependencies\\R", 2);
        assertEquals(2, sections.length, "canonical dependency section is missing");
        String section = sections[1].split("\\n## ", 2)[0];
        Map<String, Set<String>> graph = new HashMap<>();
        for (String line : section.split("\\R")) {
            Matcher row = MODULE.matcher(line);
            if (!row.matches()) {
                continue;
            }
            Set<String> dependencies = new HashSet<>();
            Matcher names = NAME.matcher(row.group(2));
            while (names.find()) {
                dependencies.add(names.group(1));
            }
            assertFalse(graph.containsKey(row.group(1)), "duplicate module row: " + row.group(1));
            graph.put(row.group(1), dependencies);
        }
        return graph;
    }

    /**
     * Reads normal module edges from Gradle project declarations.
     */
    private static Map<String, Set<String>> gradleProjects(Path root) throws IOException {
        Map<String, Set<String>> graph = new HashMap<>();
        try (Stream<Path> entries = Files.list(root)) {
            for (Path module : entries.filter(path -> path.getFileName().toString()
                    .startsWith("hyperraft-")).toList()) {
                String name = module.getFileName().toString();
                Path build = module.resolve("build.gradle.kts");
                if (name.equals("hyperraft-benchmark") || !Files.isRegularFile(build)) {
                    continue;
                }
                Set<String> dependencies = new HashSet<>();
                Matcher projects = PROJECT.matcher(Files.readString(build));
                while (projects.find()) {
                    dependencies.add(projects.group(1));
                }
                graph.put(name, dependencies);
            }
        }
        return graph;
    }

    /**
     * Walks each direct edge once while retaining the current recursion path.
     */
    private static void visit(String module, Map<String, Set<String>> graph,
                              Set<String> visited, Set<String> path) {
        if (visited.contains(module)) {
            return;
        }
        assertTrue(path.add(module), "circular module dependency at " + module);
        for (String dependency : graph.get(module)) {
            assertTrue(graph.containsKey(dependency), "unknown module: " + dependency);
            visit(dependency, graph, visited, path);
        }
        path.remove(module);
        visited.add(module);
    }

    /**
     * Locates the checked-out repository from Gradle's test working directory.
     */
    private static Path repositoryRoot() {
        Path candidate = Path.of("").toAbsolutePath();
        while (candidate != null && !Files.isRegularFile(candidate.resolve("settings.gradle.kts"))) {
            candidate = candidate.getParent();
        }
        assertTrue(candidate != null, "repository root not found");
        return candidate;
    }
}
