package com.github.nrfr.compat;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

import org.junit.Test;

public class CountryInputTest {
    @Test public void acceptsOnlyTwoAsciiLetters() {
        assertEquals("jp", CountryOverrideCoordinator.requireIso(" JP "));
        for (String candidate : new String[] {"", "J", "JPN", "J1", "中日", "../../jp"}) {
            try {
                CountryOverrideCoordinator.requireIso(candidate);
                fail("Accepted invalid ISO: " + candidate);
            } catch (IllegalArgumentException expected) { }
        }
    }

    @Test public void operatorNumericMustBeFiveOrSixDigits() {
        assertEquals("46015", CountryOverrideCoordinator.requireNumeric("46015"));
        for (String candidate : new String[] {"", "460", "46015x", "4601500"}) {
            try {
                CountryOverrideCoordinator.requireNumeric(candidate);
                fail("Accepted invalid operator numeric: " + candidate);
            } catch (IllegalStateException expected) { }
        }
    }

    @Test public void mainlandSimRestoresToCnEvenWhenReportedIsoWasSpoofed() {
        assertEquals("cn", CountryOverrideCoordinator.resolveRestoreIso("46011", "jp"));
        assertEquals("cn", CountryOverrideCoordinator.resolveRestoreIso("46015", null));
    }

    @Test public void unknownMccUsesOnlyASavedSnapshot() {
        assertEquals("jp", CountryOverrideCoordinator.resolveRestoreIso("44010", "jp"));
        assertEquals(null, CountryOverrideCoordinator.resolveRestoreIso("44010", null));
    }

    @Test public void knownMccCanSaveSnapshotWhenSimCountryIsUnavailable() {
        assertEquals("cn", CountryOverrideCoordinator.countryForNewSnapshot("46002", () -> ""));
    }

    @Test public void unknownMccNeedsAReadableCountryForNewSnapshot() {
        assertEquals("jp", CountryOverrideCoordinator.countryForNewSnapshot("44010", () -> "JP"));
        try {
            CountryOverrideCoordinator.countryForNewSnapshot("44010", () -> "");
            fail("Accepted a SIM with no country to restore");
        } catch (IllegalStateException expected) {
            assertEquals("无法读取当前 SIM 国家码，无法保存用于还原的原值。", expected.getMessage());
        }
    }
}
