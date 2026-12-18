package com.veeva.vault.toolbox.core.auth;

import org.junit.Test;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.junit.Assert.*;

/**
 * Tests for {@link ApiAccessTokens}, which recognizes Vault API access tokens, adds the {@code Bearer} prefix,
 * and decides when a token is close enough to expiring to offer a renewal.
 */
public class ApiAccessTokensTest {

    /** A fixed "today" so date math does not depend on when the test runs. */
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 10);

    /** A token value in the documented form: {@code veeva-vault-} followed by a random string. */
    private static final String BARE_TOKEN = "veeva-vault-B5A79AAD0123";

    /** A token is recognized with or without {@code Bearer}, in any capitalization of the prefix and keyword. */
    @Test
    public void recognizesTokensWithOrWithoutBearer() {
        assertTrue(ApiAccessTokens.isApiAccessToken(BARE_TOKEN));
        assertTrue(ApiAccessTokens.isApiAccessToken("Bearer " + BARE_TOKEN));
        assertTrue(ApiAccessTokens.isApiAccessToken("  bearer   " + BARE_TOKEN + "  "));
        assertTrue(ApiAccessTokens.isApiAccessToken("VEEVA-VAULT-ABC"));
    }

    /** Session IDs, blanks, a bare prefix, and the word Bearer alone are not tokens. */
    @Test
    public void rejectsValuesThatAreNotTokens() {
        assertFalse(ApiAccessTokens.isApiAccessToken(null));
        assertFalse(ApiAccessTokens.isApiAccessToken(""));
        assertFalse(ApiAccessTokens.isApiAccessToken("   "));
        assertFalse(ApiAccessTokens.isApiAccessToken("3B3C45FD240E26F0C3DB4F82BBB0C15C"));
        assertFalse(ApiAccessTokens.isApiAccessToken("veeva-vault-"));
        assertFalse(ApiAccessTokens.isApiAccessToken("Bearer"));
        assertFalse(ApiAccessTokens.isApiAccessToken("Bearerveeva-vault-ABC"));
    }

    /** The Bearer keyword is added when missing, and its capitalization and spacing are fixed when present. */
    @Test
    public void addsOrNormalizesBearerPrefix() {
        assertEquals("Bearer " + BARE_TOKEN, ApiAccessTokens.toAuthorizationValue(BARE_TOKEN));
        assertEquals("Bearer " + BARE_TOKEN, ApiAccessTokens.toAuthorizationValue("Bearer " + BARE_TOKEN));
        assertEquals("Bearer " + BARE_TOKEN, ApiAccessTokens.toAuthorizationValue("BEARER\t" + BARE_TOKEN));
        assertEquals("Bearer " + BARE_TOKEN, ApiAccessTokens.toAuthorizationValue("  bearer    " + BARE_TOKEN + "\n"));
        assertEquals("", ApiAccessTokens.toAuthorizationValue(null));
        assertEquals("", ApiAccessTokens.toAuthorizationValue("  "));
    }

    /** Stripping removes only a leading Bearer keyword followed by whitespace. */
    @Test
    public void stripsBearerKeyword() {
        assertEquals(BARE_TOKEN, ApiAccessTokens.stripBearer("Bearer " + BARE_TOKEN));
        assertEquals(BARE_TOKEN, ApiAccessTokens.stripBearer(BARE_TOKEN));
        assertEquals("Bearerveeva-vault-ABC", ApiAccessTokens.stripBearer("Bearerveeva-vault-ABC"));
    }

    /** Renewal is offered from the day fewer than ten days remain through the expiration day itself, not after. */
    @Test
    public void renewalWindowIsUnderTenDaysAndNotExpired() {
        assertFalse(ApiAccessTokens.isRenewalDue(TODAY.plusDays(10), TODAY));
        assertTrue(ApiAccessTokens.isRenewalDue(TODAY.plusDays(9), TODAY));
        assertTrue(ApiAccessTokens.isRenewalDue(TODAY.plusDays(1), TODAY));
        assertTrue(ApiAccessTokens.isRenewalDue(TODAY, TODAY));
        assertFalse(ApiAccessTokens.isRenewalDue(TODAY.minusDays(1), TODAY));
        assertFalse(ApiAccessTokens.isRenewalDue(null, TODAY));
    }

    /** A token is expired only once its last valid day is before today. */
    @Test
    public void expiredOnlyAfterLastValidDay() {
        assertFalse(ApiAccessTokens.isExpired(TODAY, TODAY));
        assertTrue(ApiAccessTokens.isExpired(TODAY.minusDays(1), TODAY));
        assertFalse(ApiAccessTokens.isExpired(null, TODAY));
    }

    /** The remaining-time text uses singular and plural forms and covers today and the past. */
    @Test
    public void describesRemainingTime() {
        assertEquals("expires today", ApiAccessTokens.describeRemainingTime(TODAY, TODAY));
        assertEquals("1 day left", ApiAccessTokens.describeRemainingTime(TODAY.plusDays(1), TODAY));
        assertEquals("9 days left", ApiAccessTokens.describeRemainingTime(TODAY.plusDays(9), TODAY));
        assertEquals("expired 1 day ago", ApiAccessTokens.describeRemainingTime(TODAY.minusDays(1), TODAY));
        assertEquals("expired 3 days ago", ApiAccessTokens.describeRemainingTime(TODAY.minusDays(3), TODAY));
        assertEquals("", ApiAccessTokens.describeRemainingTime(null, TODAY));
    }

    /** Blank expiration text means no date; malformed text is reported instead of being silently ignored. */
    @Test
    public void parsesUserEnteredExpirationDate() {
        assertEquals(Optional.of(LocalDate.of(2027, 3, 31)), ApiAccessTokens.parseExpirationDate(" 2027-03-31 "));
        assertEquals(Optional.empty(), ApiAccessTokens.parseExpirationDate(""));
        assertEquals(Optional.empty(), ApiAccessTokens.parseExpirationDate(null));
        assertThrows(DateTimeException.class, () -> ApiAccessTokens.parseExpirationDate("03/31/2027"));
        assertThrows(DateTimeException.class, () -> ApiAccessTokens.parseExpirationDate("2027-02-30"));
    }

    /** Vault date-times are read in the given zone, and date-only values are taken as they are. */
    @Test
    public void parsesVaultDates() {
        assertEquals(Optional.of(LocalDate.of(2027, 3, 31)),
                ApiAccessTokens.parseVaultDate("2027-03-31T23:59:59.000Z", ZoneOffset.UTC));
        assertEquals(Optional.of(LocalDate.of(2027, 4, 1)),
                ApiAccessTokens.parseVaultDate("2027-03-31T23:59:59.000Z", ZoneId.of("Asia/Tokyo")));
        assertEquals(Optional.of(LocalDate.of(2027, 3, 31)),
                ApiAccessTokens.parseVaultDate("2027-03-31", ZoneOffset.UTC));
        assertEquals(Optional.empty(), ApiAccessTokens.parseVaultDate("not a date", ZoneOffset.UTC));
        assertEquals(Optional.empty(), ApiAccessTokens.parseVaultDate(null, ZoneOffset.UTC));
    }

    /** Suggested names replace a trailing date from the previous name, or fall back to a default. */
    @Test
    public void suggestsTokenNames() {
        assertEquals("Vault Toolbox 2026-12-10", ApiAccessTokens.suggestTokenName(null, TODAY));
        assertEquals("Vault Toolbox 2026-12-10", ApiAccessTokens.suggestTokenName("  ", TODAY));
        assertEquals("CI Deploy 2026-12-10", ApiAccessTokens.suggestTokenName("CI Deploy 2026-09-10", TODAY));
        assertEquals("CI Deploy 2026-12-10", ApiAccessTokens.suggestTokenName("CI Deploy (2026-09-10)", TODAY));
        assertEquals("IntegrationKey 2026-12-10", ApiAccessTokens.suggestTokenName("IntegrationKey", TODAY));
    }

    /** Only the date is sent to Vault, so Vault applies its default time in the user's time zone. */
    @Test
    public void formatsExpirationForApiAsDateOnly() {
        assertEquals("2027-03-31", ApiAccessTokens.formatExpirationForApi(LocalDate.of(2027, 3, 31)));
    }
}
