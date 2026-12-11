package io.jyothirmai.clearfeed.llm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class MiniJsonTest {
    @Test
    void readsObjectsListsStringsNumbersAndLiterals() {
        Object value = MiniJson.parse(" {\"a\": [1, 2.5, \"x\", true, false, null], \"b\": {\"c\": \"d\"}} ");
        Map<?, ?> map = (Map<?, ?>) value;
        assertEquals(List.of(1.0, 2.5, "x", true, false), ((List<?>) map.get("a")).subList(0, 5));
        assertNull(((List<?>) map.get("a")).get(5));
        assertEquals(Map.of("c", "d"), map.get("b"));
    }

    @Test
    void readsEscapesIncludingUnicode() {
        assertEquals("line\n\"quoted\" \\ é/", MiniJson.parse("\"line\\n\\\"quoted\\\" \\\\ \\u00e9\\/\""));
    }

    @Test
    void quoteAndParseAreInverses() {
        String nasty = "tab\t newline\n quote\" backslash\\ bell\u0007 <b>";
        assertEquals(nasty, MiniJson.parse(MiniJson.quote(nasty)));
    }

    @Test
    void malformedInputIsRejected() {
        for (String bad : new String[] {"", "{", "{\"a\":}", "[1,]x", "\"unterminated", "{\"a\" 1}", "tru", "1 2",
                "\"bad \\q escape\"", "{\"a\":1} extra"}) {
            assertThrows(IllegalArgumentException.class, () -> MiniJson.parse(bad));
        }
    }

    @Test
    void absurdNestingIsRefusedInsteadOfOverflowingTheStack() {
        assertThrows(IllegalArgumentException.class, () -> MiniJson.parse("[".repeat(10_000)));
    }
}
