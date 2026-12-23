package org.jahia.community.sudo.config;

import org.junit.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * A number that the module cannot use takes the strictest value of its range, never its default:
 * the shortest elevation, the fewest attempts, the longest window and the oldest authenticator.
 * Only a key that is not there takes its default.
 */
public class SudoSettingsStrictestNumberTest {

    private static final String[] UNUSABLE = {"", "abc", "${env:SUDO_UNSET}", "-1", "99999999", "2147483648"};

    private static Map<String, Object> of(String key, String value) {
        Map<String, Object> properties = new HashMap<>();
        properties.put(key, value);
        return properties;
    }

    private static List<String> issues(SudoSettings settings) {
        return settings.getIssues().stream().map(issue -> issue.getField() + " " + issue.getCode())
                .collect(Collectors.toList());
    }

    @Test
    public void anUnusableDurationGivesTheShortestElevation() {
        for (String value : UNUSABLE) {
            SudoSettings settings = SudoSettings.fromProperties(of(SudoSettings.KEY_DURATION, value));

            assertEquals(value, SudoSettings.MIN_DURATION_SECONDS, settings.getDurationSeconds());
            assertTrue(value, issues(settings).contains("elevation.durationSeconds OUT_OF_RANGE")
                    || issues(settings).contains("elevation.durationSeconds PLACEHOLDER"));
        }
    }

    @Test
    public void anUnusableNumberOfAttemptsGivesTheFewestAttempts() {
        for (String value : UNUSABLE) {
            assertEquals(value, SudoSettings.MIN_MAX_ATTEMPTS,
                    SudoSettings.fromProperties(of(SudoSettings.KEY_MAX_ATTEMPTS, value)).getMaxAttempts());
        }
    }

    @Test
    public void anUnusableWindowGivesTheLongestWindow() {
        for (String value : UNUSABLE) {
            assertEquals(value, SudoSettings.MAX_ATTEMPT_WINDOW_SECONDS,
                    SudoSettings.fromProperties(of(SudoSettings.KEY_ATTEMPT_WINDOW, value)).getAttemptWindowSeconds());
        }
    }

    @Test
    public void anUnusableMinimumAgeGivesTheOldestAuthenticator() {
        for (String value : UNUSABLE) {
            assertEquals(value, SudoSettings.MAX_FACTOR_MIN_AGE_SECONDS,
                    SudoSettings.fromProperties(of(SudoSettings.KEY_FACTOR_MIN_AGE, value)).getFactorMinAgeSeconds());
        }
    }

    @Test
    public void theWarningNamesTheValueThatTheModuleUses() {
        SudoSettings settings = SudoSettings.fromProperties(of(SudoSettings.KEY_DURATION, ""));

        assertEquals(List.of("'elevation.durationSeconds' must be a number from 30 to 3600: using 30, the strictest"
                + " value"), settings.getWarnings());
    }

    @Test
    public void onlyAMissingKeyTakesItsDefault() {
        SudoSettings settings = SudoSettings.fromProperties(new HashMap<>());

        assertEquals(SudoSettings.DEFAULT_DURATION_SECONDS, settings.getDurationSeconds());
        assertEquals(SudoSettings.DEFAULT_MAX_ATTEMPTS, settings.getMaxAttempts());
        assertEquals(SudoSettings.DEFAULT_ATTEMPT_WINDOW_SECONDS, settings.getAttemptWindowSeconds());
        assertEquals(SudoSettings.DEFAULT_FACTOR_MIN_AGE_SECONDS, settings.getFactorMinAgeSeconds());
        assertTrue(settings.getIssues().isEmpty());
    }
}
