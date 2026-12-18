package com.veeva.vault.toolbox.core.auth;

import org.junit.Test;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

/**
 * Tests for {@link ApiAccessTokenRecord}, which reads the user's API access tokens from VQL rows and identifies a
 * token by name and expiration date when it must be offered for deletion.
 */
public class ApiAccessTokenRecordTest {

    /** A token's last valid day used across the tests. */
    private static final LocalDate EXPIRATION = LocalDate.of(2026, 12, 20);

    /**
     * Creates an active token.
     *
     * @param id             the record ID
     * @param name           the token name
     * @param expirationDate the last valid day, or {@code null} when it never expires
     * @return the token
     */
    private static ApiAccessTokenRecord activeToken(String id, String name, LocalDate expirationDate) {
        return new ApiAccessTokenRecord(id, name, ApiAccessTokenRecord.ACTIVE_STATUS, expirationDate, null);
    }

    /** A row with the status as a one-item picklist list and dates as date-times is read correctly. */
    @Test
    public void readsPicklistListsAndDateTimes() {
        Map<String, Object> row = new HashMap<>();
        row.put("id", "V7A000000001001");
        row.put("name__v", "Vault Toolbox 2026-09-21");
        row.put("status__v", List.of("active__v"));
        row.put("expiry_date__sys", "2026-12-20T23:59:59.000Z");
        row.put("last_used_date__sys", "2026-12-01T08:15:00.000Z");

        ApiAccessTokenRecord token = ApiAccessTokenRecord.fromQueryRow(row, ZoneOffset.UTC);

        assertEquals("V7A000000001001", token.getId());
        assertEquals("Vault Toolbox 2026-09-21", token.getName());
        assertTrue(token.isActive());
        assertEquals(EXPIRATION, token.getExpirationDate());
        assertEquals(LocalDate.of(2026, 12, 1), token.getLastUsedDate());
    }

    /** Missing values become an empty name and status, and no dates; such a token is not active. */
    @Test
    public void toleratesMissingValues() {
        Map<String, Object> row = new HashMap<>();
        row.put("id", "V7A000000001002");
        row.put("status__v", List.of());

        ApiAccessTokenRecord token = ApiAccessTokenRecord.fromQueryRow(row, ZoneOffset.UTC);

        assertEquals("", token.getName());
        assertFalse(token.isActive());
        assertNull(token.getExpirationDate());
        assertNull(token.getLastUsedDate());
    }

    /** The one active token with the given name and date is found, skipping the excluded new token. */
    @Test
    public void findsTheOnlyMatchingActiveToken() {
        ApiAccessTokenRecord oldToken = activeToken("1", "Vault Toolbox", EXPIRATION);
        ApiAccessTokenRecord newToken = activeToken("2", "Vault Toolbox", EXPIRATION);
        ApiAccessTokenRecord otherToken = activeToken("3", "CI pipeline", EXPIRATION);

        assertEquals(oldToken, ApiAccessTokenRecord.findUniqueActiveToken(
                List.of(oldToken, newToken, otherToken), "2", " Vault Toolbox ", EXPIRATION).orElse(null));
    }

    /** Nothing is suggested when two tokens match, because the wrong one could be deleted. */
    @Test
    public void findsNothingWhenTheMatchIsAmbiguous() {
        List<ApiAccessTokenRecord> tokens = List.of(
                activeToken("1", "Vault Toolbox", EXPIRATION),
                activeToken("2", "Vault Toolbox", EXPIRATION));

        assertTrue(ApiAccessTokenRecord.findUniqueActiveToken(tokens, null, "Vault Toolbox", EXPIRATION).isEmpty());
    }

    /** Inactive tokens, other dates, and a blank name never match. */
    @Test
    public void ignoresInactiveTokensOtherDatesAndBlankNames() {
        ApiAccessTokenRecord inactiveToken = new ApiAccessTokenRecord("1", "Vault Toolbox", "inactive__v", EXPIRATION, null);
        ApiAccessTokenRecord laterToken = activeToken("2", "Vault Toolbox", EXPIRATION.plusDays(1));
        ApiAccessTokenRecord neverExpiringToken = activeToken("3", "Unnamed", null);
        List<ApiAccessTokenRecord> tokens = List.of(inactiveToken, laterToken, neverExpiringToken);

        assertTrue(ApiAccessTokenRecord.findUniqueActiveToken(tokens, null, "Vault Toolbox", EXPIRATION).isEmpty());
        assertTrue(ApiAccessTokenRecord.findUniqueActiveToken(tokens, null, "", null).isEmpty());
        assertEquals(neverExpiringToken, ApiAccessTokenRecord.findUniqueActiveToken(tokens, null, "Unnamed", null).orElse(null));
    }

    /**
     * An expired token that Vault still reports as active, as observed on a live Vault, cannot sign in and is
     * skipped when looking for the token a sign-in used.
     */
    @Test
    public void skipsExpiredTokensThatVaultStillReportsAsActive() {
        LocalDate today = LocalDate.of(2026, 12, 11);
        ApiAccessTokenRecord expiredButActive = activeToken("1", "Old token", LocalDate.of(2026, 12, 9));
        ApiAccessTokenRecord currentToken = activeToken("2", "Vault Toolbox", EXPIRATION);

        assertFalse(expiredButActive.isUsable(today));
        assertTrue(expiredButActive.isActive());
        assertTrue(currentToken.isUsable(today));
        assertEquals(currentToken, ApiAccessTokenRecord.findOnlyUsableToken(List.of(expiredButActive, currentToken), today).orElse(null));
        assertTrue(ApiAccessTokenRecord.findOnlyUsableToken(List.of(expiredButActive), today).isEmpty());
        assertTrue(ApiAccessTokenRecord.findOnlyUsableToken(List.of(currentToken, activeToken("3", "Other", null)), today).isEmpty());
    }
}
