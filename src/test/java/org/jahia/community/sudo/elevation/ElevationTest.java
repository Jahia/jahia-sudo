package org.jahia.community.sudo.elevation;

import org.junit.Test;

import java.util.Optional;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

public class ElevationTest {

    /** An identifier of an elevation: 128 bits, in hexadecimal. */
    private static final String ID = "0123456789abcdef0123456789abcdef";

    private static Elevation sample() {
        return new Elevation("/users/ab/alice", "/users/root", 1_000L, 901_000L, "admins", "password",
                new Elevation.Stamp("gen-1", 42L));
    }

    @Test
    public void survivesARoundTripThroughItsSessionForm() {
        Optional<Elevation> decoded = Elevation.decode(sample().encode());

        assertTrue(decoded.isPresent());
        Elevation elevation = decoded.get();
        assertEquals("/users/ab/alice", elevation.getRealUserPath());
        assertEquals("/users/root", elevation.getTargetUserPath());
        assertEquals(1_000L, elevation.getGrantedAt());
        assertEquals(901_000L, elevation.getExpiresAt());
        assertEquals("admins", elevation.getRuleId());
        assertEquals("password", elevation.getProof());
        assertEquals("gen-1", elevation.getGeneration());
        assertEquals(42L, elevation.getEpoch());
    }

    @Test
    public void theSessionFormIsAPlainString() {
        // A JDK type only: a clustered session store must be able to load it without this bundle.
        assertEquals(String.class, sample().encode().getClass());
    }

    @Test
    public void tellsWhetherItHasExpired() {
        Elevation elevation = sample();

        assertFalse(elevation.isExpiredAt(900_999L));
        assertTrue(elevation.isExpiredAt(901_000L));
        assertTrue(elevation.isExpiredAt(901_001L));
    }

    @Test
    public void givesTheSecondsThatRemain() {
        Elevation elevation = sample();

        assertEquals(900L, elevation.remainingSecondsAt(1_000L));
        assertEquals(1L, elevation.remainingSecondsAt(900_500L));
        assertEquals(0L, elevation.remainingSecondsAt(901_000L));
        assertEquals(0L, elevation.remainingSecondsAt(999_999L));
    }

    @Test
    public void rejectsTextThatIsNotAnElevation() {
        assertFalse(Elevation.decode(null).isPresent());
        assertFalse(Elevation.decode("").isPresent());
        assertFalse(Elevation.decode("garbage").isPresent());
        assertFalse(Elevation.decode("v3|/users/a|/users/root|1|2|r|password|g|" + ID).isPresent());
        assertFalse(Elevation.decode("v9|/users/a|/users/root|1|2|r|password|g|0").isPresent());
    }

    @Test
    public void rejectsTheFormOfAnEarlierVersionSoThatItsElevationEnds() {
        // Version 1 had no revocation epoch: its record cannot be checked against the epoch of the cluster.
        assertFalse(Elevation.decode("v1|/users/a|/users/root|1|2|r|password|g").isPresent());
        // Version 2 had no identifier: an end of this one elevation could not be told to the other nodes.
        assertFalse(Elevation.decode("v2|/users/a|/users/root|1|2|r|password|g|0").isPresent());
    }

    @Test
    public void eachNewElevationGetsItsOwnIdentifierOf128Bits() {
        Elevation first = sample();
        Elevation second = sample();

        assertTrue(first.getId(), first.getId().matches("[0-9a-f]{32}"));
        assertNotEquals("the same values, another elevation", first.getId(), second.getId());
    }

    @Test
    public void theIdentifierSurvivesTheRoundTrip() {
        Elevation elevation = sample();

        assertEquals(elevation.getId(), Elevation.decode(elevation.encode()).orElseThrow().getId());
        assertEquals(ID, Elevation.decode("v3|/users/a|/users/root|1|2|r|password|g|0|" + ID).orElseThrow().getId());
    }

    @Test
    public void rejectsAnIdentifierThatIsNotOf128BitsInLowerCaseHexadecimal() {
        assertFalse(Elevation.decode("v3|/users/a|/users/root|1|2|r|password|g|0|").isPresent());
        assertFalse(Elevation.decode("v3|/users/a|/users/root|1|2|r|password|g|0|" + ID.substring(1)).isPresent());
        assertFalse(Elevation.decode("v3|/users/a|/users/root|1|2|r|password|g|0|" + ID + "0").isPresent());
        assertFalse(Elevation.decode("v3|/users/a|/users/root|1|2|r|password|g|0|" + ID.toUpperCase()).isPresent());
        assertFalse(Elevation.decode("v3|/users/a|/users/root|1|2|r|password|g|0|" + "g".repeat(32)).isPresent());
    }

    @Test(expected = IllegalArgumentException.class)
    public void refusesAnIdentifierThatIsNotValid() {
        new Elevation("/users/a", "/users/root", 1L, 2L, "r", "password", new Elevation.Stamp("g", 0L)).withId("short");
    }

    @Test
    public void rejectsAnEpochThatIsNotANumberOrIsNegative() {
        assertFalse(Elevation.decode("v3|/users/a|/users/root|1|2|r|password|g|x|" + ID).isPresent());
        assertFalse(Elevation.decode("v3|/users/a|/users/root|1|2|r|password|g|-1|" + ID).isPresent());
        assertFalse(Elevation.decode("v3|/users/a|/users/root|1|2|r|password|g||" + ID).isPresent());
    }

    @Test(expected = IllegalArgumentException.class)
    public void refusesANegativeEpoch() {
        new Elevation("/users/a", "/users/root", 1L, 2L, "r", "password", new Elevation.Stamp("g", -1L));
    }

    @Test
    public void rejectsNumbersThatDoNotParseOrAreInconsistent() {
        assertFalse(Elevation.decode("v3|/users/a|/users/root|x|2|r|password|g|0|" + ID).isPresent());
        assertFalse(Elevation.decode("v3|/users/a|/users/root|5|y|r|password|g|0|" + ID).isPresent());
        assertFalse("expiry before grant", Elevation.decode("v3|/users/a|/users/root|5|4|r|password|g|0|" + ID).isPresent());
    }

    @Test
    public void rejectsPathsThatAreNotAbsolute() {
        assertFalse(Elevation.decode("v3|users/a|/users/root|1|2|r|password|g|0|" + ID).isPresent());
        assertFalse(Elevation.decode("v3|/users/a|root|1|2|r|password|g|0|" + ID).isPresent());
    }

    @Test(expected = IllegalArgumentException.class)
    public void refusesAFieldThatContainsTheSeparator() {
        new Elevation("/users/a|b", "/users/root", 1L, 2L, "r", "password", new Elevation.Stamp("g", 0L));
    }

    @Test(expected = IllegalArgumentException.class)
    public void refusesAnExpiryThatIsNotAfterTheGrant() {
        new Elevation("/users/a", "/users/root", 5L, 5L, "r", "password", new Elevation.Stamp("g", 0L));
    }

    @Test
    public void acceptsAWellFormedRecord() {
        assertTrue(Elevation.decode("v3|/users/a|/users/root|1|2|r|password|g|0|" + ID).isPresent());
    }

    @Test(expected = IllegalArgumentException.class)
    public void refusesAMissingGeneration() {
        new Elevation("/users/a", "/users/root", 1L, 2L, "r", "password", new Elevation.Stamp("", 0L));
    }

    @Test(expected = IllegalArgumentException.class)
    public void refusesAMissingField() {
        new Elevation("/users/a", null, 1L, 2L, "r", "password", new Elevation.Stamp("g", 0L));
    }
}
