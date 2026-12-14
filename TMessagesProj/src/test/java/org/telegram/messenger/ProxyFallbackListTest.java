package org.telegram.messenger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public class ProxyFallbackListTest {

    private static final String PLAIN = "0123456789abcdef0123456789abcdef";
    private static final String FAKE_TLS = "ee0123456789abcdef0123456789abcdef7777772e676f6f676c652e636f6d";

    @Test
    public void parsesLinksInOrderAndSkipsCommentsAndDuplicates() {
        String text = "# Soneta proxy list\n"
                + "\n"
                + "tg://proxy?server=1.2.3.4&port=443&secret=" + FAKE_TLS + "\n"
                + "https://t.me/proxy?server=Proxy.Example.com&port=8443&secret=dd" + PLAIN + "\r\n"
                + "tg://proxy?server=1.2.3.4&port=443&secret=" + FAKE_TLS.toUpperCase() + "\n";
        List<ProxyFallbackList.Entry> entries = ProxyFallbackList.parse(text);
        assertEquals(2, entries.size());
        assertEquals("1.2.3.4", entries.get(0).host);
        assertEquals(443, entries.get(0).port);
        assertEquals(FAKE_TLS, entries.get(0).secret);
        assertEquals("proxy.example.com", entries.get(1).host);
        assertEquals("dd" + PLAIN, entries.get(1).secret);
    }

    @Test
    public void dropsInvalidEntries() {
        assertNull(ProxyFallbackList.parseLink("tg://socks?server=1.2.3.4&port=1080"));
        assertNull(ProxyFallbackList.parseLink("tg://proxy?server=1.2.3.4&port=0&secret=" + PLAIN));
        assertNull(ProxyFallbackList.parseLink("tg://proxy?server=1.2.3.4&port=70000&secret=" + PLAIN));
        assertNull(ProxyFallbackList.parseLink("tg://proxy?server=1.2.3.4&port=443&secret=abc"));
        assertNull(ProxyFallbackList.parseLink("tg://proxy?server=1.2.3.4&port=443"));
        assertNull(ProxyFallbackList.parseLink("tg://proxy?server=300.2.3.4&port=443&secret=" + PLAIN));
        assertNull(ProxyFallbackList.parseLink("tg://proxy?server=bad_host&port=443&secret=" + PLAIN));
        assertNull(ProxyFallbackList.parseLink("tg://proxy?server=2001:db8::1&port=443&secret=" + PLAIN));
        assertNull(ProxyFallbackList.parseLink("tg://proxy?server=1.2.3.4&port=443&secret=ee" + PLAIN));
        assertNull(ProxyFallbackList.parseLink("tg://proxy?server=%zz&port=443&secret=" + PLAIN));
    }

    @Test
    public void validatesHosts() {
        assertTrue(ProxyFallbackList.isValidHost("10.0.0.1"));
        assertTrue(ProxyFallbackList.isValidHost("a-b.example.org"));
        assertFalse(ProxyFallbackList.isValidHost("1.2.3"));
        assertFalse(ProxyFallbackList.isValidHost("-a.example.org"));
        assertFalse(ProxyFallbackList.isValidHost(""));
    }

    @Test
    public void capsTheListLength() {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < ProxyFallbackList.MAX_ENTRIES + 10; i++) {
            text.append("tg://proxy?server=10.0.").append(i / 250).append('.').append(i % 250)
                    .append("&port=443&secret=").append(PLAIN).append('\n');
        }
        assertEquals(ProxyFallbackList.MAX_ENTRIES, ProxyFallbackList.parse(text.toString()).size());
    }

    @Test
    public void candidatesPutTheLastGoodProxyFirstAndSkipFailedOnes() {
        ProxyFallbackList.Entry a = new ProxyFallbackList.Entry("1.1.1.1", 443, PLAIN);
        ProxyFallbackList.Entry b = new ProxyFallbackList.Entry("2.2.2.2", 443, PLAIN);
        ProxyFallbackList.Entry c = new ProxyFallbackList.Entry("3.3.3.3", 443, PLAIN);
        List<ProxyFallbackList.Entry> list = Arrays.asList(a, b, c);

        assertEquals(Arrays.asList(c, a, b), ProxyFallbackList.candidates(list, c, Collections.emptySet()));
        assertEquals(Arrays.asList(a, c), ProxyFallbackList.candidates(list, null, Collections.singleton(b)));
        assertEquals(Arrays.asList(a, b), ProxyFallbackList.candidates(list, c, Collections.singleton(c)));

        ProxyFallbackList.Entry unlisted = new ProxyFallbackList.Entry("4.4.4.4", 443, PLAIN);
        assertEquals(Arrays.asList(unlisted, a, b, c), ProxyFallbackList.candidates(list, unlisted, Collections.emptySet()));
    }
}
