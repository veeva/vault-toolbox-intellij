package com.veeva.vault.toolbox.core.auth;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * One {@code api_access_token__sys} record as returned by VQL: the token's metadata, never its value,
 * which Vault returns only when the token is created.
 */
public final class ApiAccessTokenRecord {

    /** Status value of a token that can still be used to sign in. */
    public static final String ACTIVE_STATUS = "active__v";

    private final String id;
    private final String name;
    private final String status;
    private final LocalDate expirationDate;
    private final LocalDate lastUsedDate;

    /**
     * Creates a token record.
     *
     * @param id             the record ID
     * @param name           the token's name, or {@code null}
     * @param status         the status value, such as {@code active__v}, or {@code null}
     * @param expirationDate the last day the token is valid, or {@code null} when it never expires
     * @param lastUsedDate   the day the token was last used to sign in, or {@code null} when never used
     */
    public ApiAccessTokenRecord(String id, String name, String status, LocalDate expirationDate, LocalDate lastUsedDate) {
        this.id = id;
        this.name = name == null ? "" : name;
        this.status = status == null ? "" : status;
        this.expirationDate = expirationDate;
        this.lastUsedDate = lastUsedDate;
    }

    /**
     * Builds a record from one VQL result row. Picklist fields such as {@code status__v} may come back as a
     * one-item list, and dates as date-times, so both forms are accepted.
     *
     * @param row  the row's field values keyed by field name
     * @param zone the zone to read date-times in, normally the system default zone
     * @return the record
     */
    public static ApiAccessTokenRecord fromQueryRow(Map<String, Object> row, ZoneId zone) {
        return new ApiAccessTokenRecord(
                text(row.get("id")),
                text(row.get("name__v")),
                text(row.get("status__v")),
                ApiAccessTokens.parseVaultDate(text(row.get("expiry_date__sys")), zone).orElse(null),
                ApiAccessTokens.parseVaultDate(text(row.get("last_used_date__sys")), zone).orElse(null));
    }

    /**
     * Turns a VQL field value into text, unwrapping a one-item picklist list.
     *
     * @param value the field value
     * @return the text, or {@code null} when the value is {@code null} or an empty list
     */
    private static String text(Object value) {
        if (value instanceof Collection<?> values) {
            return values.isEmpty() ? null : text(values.iterator().next());
        }
        return value == null ? null : value.toString();
    }

    /**
     * Finds the one active token with a given name and expiration date, for example the token a renewal replaced
     * or the token behind the current connection. Vault never returns token values, so name and date are the only
     * way to tell tokens apart; the result is empty unless exactly one token qualifies, so a wrong token is never
     * suggested.
     *
     * @param tokens         the user's tokens
     * @param excludedId     the record ID of a token to skip, such as the token that replaced the old one, or {@code null}
     * @param name           the token's name; when blank, nothing is matched
     * @param expirationDate the token's last valid day, or {@code null} when it never expires or is unknown
     * @return the token, or empty when it cannot be identified with certainty
     */
    public static Optional<ApiAccessTokenRecord> findUniqueActiveToken(List<ApiAccessTokenRecord> tokens, String excludedId,
                                                                       String name, LocalDate expirationDate) {
        if (name == null || name.isBlank()) {
            return Optional.empty();
        }
        List<ApiAccessTokenRecord> matches = new ArrayList<>();
        for (ApiAccessTokenRecord token : tokens) {
            if (token.isActive()
                    && !Objects.equals(token.getId(), excludedId)
                    && token.getName().equals(name.trim())
                    && Objects.equals(token.getExpirationDate(), expirationDate)) {
                matches.add(token);
            }
        }
        return matches.size() == 1 ? Optional.of(matches.get(0)) : Optional.empty();
    }

    /**
     * @return the record ID
     */
    public String getId() {
        return id;
    }

    /**
     * @return the token's name, or an empty string
     */
    public String getName() {
        return name;
    }

    /**
     * @return the status value, such as {@code active__v}, or an empty string
     */
    public String getStatus() {
        return status;
    }

    /**
     * Tells whether Vault reports the token as active. Vault keeps a token's status at {@code active__v} for some
     * time after its expiration date has passed, so use {@link #isUsable} to know whether it can still sign in.
     *
     * @return {@code true} when the status is {@code active__v}
     */
    public boolean isActive() {
        return ACTIVE_STATUS.equals(status);
    }

    /**
     * Tells whether the token can still be used to sign in: Vault reports it as active and its expiration date
     * has not passed.
     *
     * @param today the current date
     * @return {@code true} when the token is active and not expired
     */
    public boolean isUsable(LocalDate today) {
        return isActive() && !ApiAccessTokens.isExpired(expirationDate, today);
    }

    /**
     * Finds the only token that can still sign in, for example to learn the expiration date of the token a
     * successful sign-in just used. Expired tokens that Vault still reports as active are skipped, because a
     * sign-in that succeeded cannot have used them.
     *
     * @param tokens the user's tokens
     * @param today  the current date
     * @return the token, or empty when there is none or more than one
     */
    public static Optional<ApiAccessTokenRecord> findOnlyUsableToken(List<ApiAccessTokenRecord> tokens, LocalDate today) {
        List<ApiAccessTokenRecord> usableTokens = tokens.stream().filter(token -> token.isUsable(today)).toList();
        return usableTokens.size() == 1 ? Optional.of(usableTokens.get(0)) : Optional.empty();
    }

    /**
     * @return the last day the token is valid, or {@code null} when it never expires
     */
    public LocalDate getExpirationDate() {
        return expirationDate;
    }

    /**
     * @return the day the token was last used to sign in, or {@code null} when never used
     */
    public LocalDate getLastUsedDate() {
        return lastUsedDate;
    }
}
