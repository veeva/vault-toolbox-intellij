package com.veeva.vault.toolbox.core.auth;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.Optional;

/**
 * Rules for Vault API access tokens, introduced in Vault 26R2.
 * <p>
 * A token value always starts with {@code veeva-vault-}. Vault accepts it in the {@code Authorization}
 * header after the {@code Bearer} keyword, in the same place a session ID would go. This class turns
 * whatever the user pasted into that header value and does the date math for token expiration and renewal.
 */
public final class ApiAccessTokens {

    /** Prefix that every Vault API access token value starts with. */
    public static final String TOKEN_PREFIX = "veeva-vault-";

    /** Keyword that must precede the token value in the {@code Authorization} header, including the trailing space. */
    public static final String BEARER_PREFIX = "Bearer ";

    /** A token expiring in fewer than this many days is close enough to expiration to offer renewal. */
    public static final int RENEWAL_WINDOW_DAYS = 10;

    /** Expiration offered by default when generating a new token; Vault allows tokens to last up to 90 days. */
    public static final int DEFAULT_LIFETIME_DAYS = 90;

    /**
     * Prevents instantiation of this utility class.
     */
    private ApiAccessTokens() {
    }

    /**
     * Tells whether a value entered by the user is an API access token, with or without the {@code Bearer} keyword.
     *
     * @param value the raw value, which may be {@code null}, padded with whitespace, or start with {@code Bearer}
     * @return {@code true} if the value, once the optional {@code Bearer} keyword is removed, starts with {@code veeva-vault-}
     */
    public static boolean isApiAccessToken(String value) {
        String bareToken = stripBearer(value);
        return bareToken.length() > TOKEN_PREFIX.length()
                && bareToken.regionMatches(true, 0, TOKEN_PREFIX, 0, TOKEN_PREFIX.length());
    }

    /**
     * Returns the bare token value without the {@code Bearer} keyword or surrounding whitespace.
     *
     * @param value the raw value, which may be {@code null}
     * @return the bare token, or an empty string when the value is {@code null} or blank
     */
    public static String stripBearer(String value) {
        if (value == null) {
            return "";
        }
        String trimmedValue = value.trim();
        String bearerKeyword = BEARER_PREFIX.trim();
        if (trimmedValue.length() > bearerKeyword.length()
                && trimmedValue.regionMatches(true, 0, bearerKeyword, 0, bearerKeyword.length())
                && Character.isWhitespace(trimmedValue.charAt(bearerKeyword.length()))) {
            return trimmedValue.substring(bearerKeyword.length()).trim();
        }
        return trimmedValue;
    }

    /**
     * Builds the {@code Authorization} header value for a token, adding the {@code Bearer} keyword when it is
     * missing and fixing its capitalization and spacing when it is present.
     *
     * @param value the raw token value as the user entered it
     * @return {@code Bearer veeva-vault-...}, or an empty string when the value is {@code null} or blank
     */
    public static String toAuthorizationValue(String value) {
        String bareToken = stripBearer(value);
        if (bareToken.isEmpty()) {
            return "";
        }
        return BEARER_PREFIX + bareToken;
    }

    /**
     * Parses an expiration date typed by the user in ISO format.
     *
     * @param text the text to parse, for example {@code 2027-03-31}; may be {@code null} or blank
     * @return the date, or empty when the text is {@code null} or blank
     * @throws DateTimeParseException if the text is not blank and is not a valid {@code YYYY-MM-DD} date
     */
    public static Optional<LocalDate> parseExpirationDate(String text) {
        if (text == null || text.isBlank()) {
            return Optional.empty();
        }
        return Optional.of(LocalDate.parse(text.trim()));
    }

    /**
     * Converts a date-time returned by Vault, such as {@code expiry_date__sys}, to a calendar date in the given zone.
     * Values that hold only a date are returned as is.
     *
     * @param vaultDateTime the Vault value, for example {@code 2027-03-31T23:59:59.000Z}
     * @param zone          the zone to read the date in, normally the system default zone
     * @return the calendar date, or empty when the value is {@code null}, blank, or not a recognizable date
     */
    public static Optional<LocalDate> parseVaultDate(String vaultDateTime, ZoneId zone) {
        if (vaultDateTime == null || vaultDateTime.isBlank()) {
            return Optional.empty();
        }
        String trimmedValue = vaultDateTime.trim();
        try {
            return Optional.of(Instant.parse(trimmedValue).atZone(zone).toLocalDate());
        } catch (DateTimeException notAnInstant) {
            try {
                return Optional.of(OffsetDateTime.parse(trimmedValue).atZoneSameInstant(zone).toLocalDate());
            } catch (DateTimeException notAnOffsetDateTime) {
                try {
                    return Optional.of(LocalDate.parse(trimmedValue.length() >= 10 ? trimmedValue.substring(0, 10) : trimmedValue));
                } catch (DateTimeException notADate) {
                    return Optional.empty();
                }
            }
        }
    }

    /**
     * Counts the whole days from one date until a token's expiration date.
     *
     * @param expirationDate the last day the token is valid
     * @param today          the current date
     * @return {@code 0} when the token expires today, a negative number when it has already expired
     */
    public static long daysUntilExpiration(LocalDate expirationDate, LocalDate today) {
        return ChronoUnit.DAYS.between(today, expirationDate);
    }

    /**
     * Tells whether a token is close enough to its expiration date that the user should be offered a renewal:
     * it has not expired yet and fewer than {@link #RENEWAL_WINDOW_DAYS} days remain.
     *
     * @param expirationDate the last day the token is valid, or {@code null} when it is unknown or never expires
     * @param today          the current date
     * @return {@code true} if a renewal should be offered
     */
    public static boolean isRenewalDue(LocalDate expirationDate, LocalDate today) {
        if (expirationDate == null) {
            return false;
        }
        long remainingDays = daysUntilExpiration(expirationDate, today);
        return remainingDays >= 0 && remainingDays < RENEWAL_WINDOW_DAYS;
    }

    /**
     * Tells whether a token's expiration date has already passed.
     *
     * @param expirationDate the last day the token is valid, or {@code null} when it is unknown or never expires
     * @param today          the current date
     * @return {@code true} if the expiration date is before today
     */
    public static boolean isExpired(LocalDate expirationDate, LocalDate today) {
        return expirationDate != null && expirationDate.isBefore(today);
    }

    /**
     * Describes how long a token remains valid, for display next to its expiration date.
     *
     * @param expirationDate the last day the token is valid, or {@code null} when unknown
     * @param today          the current date
     * @return text such as {@code expires today}, {@code 1 day left}, {@code 12 days left} or {@code expired 3 days ago};
     *         an empty string when the date is unknown
     */
    public static String describeRemainingTime(LocalDate expirationDate, LocalDate today) {
        if (expirationDate == null) {
            return "";
        }
        long remainingDays = daysUntilExpiration(expirationDate, today);
        if (remainingDays == 0) {
            return "expires today";
        }
        if (remainingDays > 0) {
            return remainingDays + (remainingDays == 1 ? " day left" : " days left");
        }
        long elapsedDays = -remainingDays;
        return "expired " + elapsedDays + (elapsedDays == 1 ? " day ago" : " days ago");
    }

    /**
     * Suggests a name for a newly generated token so the user can tell it apart in their Vault profile.
     *
     * @param previousName the name of the token being replaced, or {@code null} when unknown
     * @param today        the current date
     * @return the previous name with today's date in place of any trailing date, or {@code Vault Toolbox <date>}
     */
    public static String suggestTokenName(String previousName, LocalDate today) {
        String baseName = previousName == null ? "" : previousName.trim()
                .replaceAll("\\s*\\(?\\d{4}-\\d{2}-\\d{2}\\)?$", "")
                .trim();
        if (baseName.isEmpty()) {
            baseName = "Vault Toolbox";
        }
        return baseName + " " + today;
    }

    /**
     * Formats an expiration date for the {@code expiry_date__v} parameter of the Generate API Access Token endpoints.
     * Only the date is sent, so Vault applies its documented default of 23:59:59 in the user's time zone.
     *
     * @param expirationDate the last day the token should be valid
     * @return the date in {@code YYYY-MM-DD} form
     */
    public static String formatExpirationForApi(LocalDate expirationDate) {
        return expirationDate.toString();
    }
}
