package com.veeva.vault.toolbox.intellij.credentials;

import com.veeva.vault.toolbox.intellij.settings.Vault;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;

/**
 * Tests for {@link CredentialLabels#suggest}, which suggests labels for new saved credentials.
 */
public class CredentialLabelsTest {

    /** The label names the Vault and the part of the username before the {@code @}. */
    @Test
    public void namesVaultAndUser() {
        assertEquals("PromoMats Sandbox · jdoe", CredentialLabels.suggest("PromoMats Sandbox",
                "myvault.veevavault.com", "jdoe@example.com", Vault.AuthenticationType.BASIC, List.of()));
    }

    /** Without a Vault name from Vault, the first part of the DNS stands in; without a user, the Vault part stands alone. */
    @Test
    public void fallsBackToShortDns() {
        assertEquals("myvault · jdoe", CredentialLabels.suggest("Unknown", "myvault.veevavault.com",
                "jdoe@example.com", Vault.AuthenticationType.BASIC, List.of()));
        assertEquals("myvault", CredentialLabels.suggest(null, "myvault.veevavault.com", null,
                Vault.AuthenticationType.API_TOKEN, List.of()));
    }

    /** A taken label gets the sign-in method, then a number, compared without regard to case. */
    @Test
    public void neverSuggestsATakenLabel() {
        List<String> taken = List.of("promomats sandbox · JDOE");
        assertEquals("PromoMats Sandbox · jdoe (API token)", CredentialLabels.suggest("PromoMats Sandbox",
                "myvault.veevavault.com", "jdoe@example.com", Vault.AuthenticationType.API_TOKEN, taken));

        List<String> bothTaken = List.of("PromoMats Sandbox · jdoe", "PromoMats Sandbox · jdoe (session ID)");
        assertEquals("PromoMats Sandbox · jdoe (session ID) (2)", CredentialLabels.suggest("PromoMats Sandbox",
                "myvault.veevavault.com", "jdoe@example.com", Vault.AuthenticationType.SESSION_ID, bothTaken));
    }

    /** DNS and username helpers cope with values that have no dot or no {@code @}, and with blanks. */
    @Test
    public void handlesUnusualInput() {
        assertEquals("localhost", CredentialLabels.shortDns("localhost"));
        assertEquals("Vault", CredentialLabels.shortDns(" "));
        assertEquals("integration", CredentialLabels.userPart("integration"));
        assertEquals("", CredentialLabels.userPart(null));
    }
}
