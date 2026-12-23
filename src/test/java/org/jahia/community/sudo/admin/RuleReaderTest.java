package org.jahia.community.sudo.admin;

import org.junit.Test;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class RuleReaderTest {

    private static List<String> ids(Map<String, String> raw) {
        return RuleReader.read(raw).stream().map(RuleForm::getId).collect(Collectors.toList());
    }

    @Test
    public void readsTheRulesOrderedByIdentifierWithTheirAttributes() {
        List<RuleForm> rules = RuleReader.read(Map.of(
                "rule.ops.users", "carol",
                "rule.admins.users", "alice, bob",
                "rule.admins.target", "root",
                "enabled", "true"));

        assertEquals(List.of("admins", "ops"), rules.stream().map(RuleForm::getId).collect(Collectors.toList()));
        assertEquals(List.of("alice", "bob"), rules.get(0).getUsers());
        assertEquals("root", rules.get(0).getTarget());
    }

    @Test
    public void readsARuleThatTheModuleSkipsSoThatThePageShowsIt() {
        assertEquals(List.of("bad id"), ids(Map.of("rule.bad id.users", "alice")));
    }

    @Test
    public void readsNoRuleFromAKeyWhoseIdentifierHoldsADotOrIsTooLong() {
        assertEquals(List.of(), ids(Map.of("rule.a.b.users", "alice")));
        assertEquals(List.of(), ids(Map.of("rule." + "x".repeat(256) + ".users", "alice")));
        assertEquals(List.of("x".repeat(255)), ids(Map.of("rule." + "x".repeat(255) + ".users", "alice")));
    }

    @Test
    public void theKeyOfARuleMatchesOnlyAKnownAttribute() {
        assertTrue(RuleReader.RULE_KEY.matcher("rule.admins.proofs").matches());
        assertFalse(RuleReader.RULE_KEY.matcher("rule.admins.other").matches());
        assertFalse(RuleReader.RULE_KEY.matcher("rule..users").matches());
    }
}
