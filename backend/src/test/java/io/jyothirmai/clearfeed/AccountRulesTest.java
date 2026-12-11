package io.jyothirmai.clearfeed;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class AccountRulesTest {
    @Test
    void usernamesAreTrimmedAndLowercased() {
        assertEquals("maya_1", AccountRules.normalizeUsername("  Maya_1 "));
    }

    @Test
    void badUsernamesAreRejected() {
        for (String bad : new String[] {null, "", "ab", "has space", "dash-ed", "café", "a".repeat(31)}) {
            assertThrows(IllegalArgumentException.class, () -> AccountRules.normalizeUsername(bad));
        }
    }

    @Test
    void passwordLengthLimitsAreEnforced() {
        AccountRules.checkPassword("12345678");
        AccountRules.checkPassword("a".repeat(72));
        assertThrows(IllegalArgumentException.class, () -> AccountRules.checkPassword(null));
        assertThrows(IllegalArgumentException.class, () -> AccountRules.checkPassword("1234567"));
        assertThrows(IllegalArgumentException.class, () -> AccountRules.checkPassword("a".repeat(73)));
    }

    @Test
    void passwordLimitCountsBytesNotCharacters() {
        // 37 two-byte characters = 74 bytes, which bcrypt would silently cut short.
        assertThrows(IllegalArgumentException.class, () -> AccountRules.checkPassword("é".repeat(37)));
        AccountRules.checkPassword("é".repeat(36));
    }
}
