package org.jahia.community.sudo.config;

import org.junit.Test;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

/**
 * The file that opens the GraphQL API to the sudo fields. A grant that is added opens the API wider,
 * and a block that is added to it applies the scope to more requests than the pages of this Jahia:
 * a change of either must be a decision, so this test fails on it.
 */
public class ApiScopeFileTest {

    private static final String FILE = "/META-INF/configurations/org.jahia.bundles.api.authorization-jahia-sudo.yml";

    private static List<String> lines() throws IOException {
        try (InputStream in = ApiScopeFileTest.class.getResourceAsStream(FILE)) {
            assertNotNull("the file of the scope is a resource of the module", in);
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                return reader.lines().filter(line -> !line.trim().isEmpty() && !line.trim().startsWith("#"))
                        .collect(Collectors.toList());
            }
        }
    }

    @Test
    public void appliesTheScopeToTheRequestsOfTheHostedPagesOnly() throws IOException {
        List<String> lines = lines();
        int start = lines.indexOf("  auto_apply:");

        assertEquals("the block auto_apply is there once", lines.lastIndexOf("  auto_apply:"), start);
        assertEquals(List.of("  auto_apply:", "  - origin: \"hosted\""), lines.subList(start, lines.size()));
    }

    @Test
    public void grantsTheSudoFieldsAndTypesOfTheApiAndNothingElse() throws IOException {
        List<String> grants = new ArrayList<>();
        for (String line : lines()) {
            if (line.startsWith("  - api: ")) {
                grants.add(line.substring("  - api: ".length()).replace("\"", ""));
            }
        }

        assertEquals(List.of("graphql.Query.sudo", "graphql.Mutation.sudo", "graphql.SudoQuery",
                "graphql.SudoMutation", "graphql.SudoResult", "graphql.SudoStatus", "graphql.SudoTarget",
                "graphql.SudoProof", "graphql.SudoSettings", "graphql.SudoRule", "graphql.SudoSettingsIssue",
                "graphql.SudoSettingsSaveResult"), grants);
    }

    @Test
    public void namesOneScopeOnly() throws IOException {
        List<String> scopes = lines().stream().filter(line -> !line.startsWith(" ") && line.endsWith(":"))
                .collect(Collectors.toList());

        assertEquals(List.of("jahia-sudo:"), scopes);
        assertEquals(List.of("---"), lines().stream().filter(line -> line.startsWith("---")).collect(Collectors.toList()));
    }
}
