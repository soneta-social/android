package org.telegram.messenger;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

public class TelegramDirectProbeTest {

    private static final byte[] NONCE = {1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16};

    @Test
    public void buildsReqPqMulti() {
        byte[] message = TelegramDirectProbe.reqPqMulti(NONCE, 1_700_000_000_123L);
        assertEquals(40, message.length);
        assertArrayEquals(new byte[8], Arrays.copyOfRange(message, 0, 8));
        long messageId = 0;
        for (int i = 7; i >= 0; i--) {
            messageId = messageId << 8 | (message[8 + i] & 0xff);
        }
        assertEquals(1_700_000_000L << 32, messageId);
        assertEquals(20, TelegramDirectProbe.readInt(message, 16));
        assertEquals(0xbe7e8ef1, TelegramDirectProbe.readInt(message, 20));
        assertArrayEquals(NONCE, Arrays.copyOfRange(message, 24, 40));
    }

    @Test
    public void framesPackets() {
        byte[] packet = TelegramDirectProbe.packet(new byte[]{7, 8, 9});
        assertArrayEquals(new byte[]{3, 0, 0, 0, 7, 8, 9}, packet);
    }

    @Test
    public void recognizesResPq() {
        byte[] payload = new byte[84];
        payload[20] = 0x63;
        payload[21] = 0x24;
        payload[22] = 0x16;
        payload[23] = 0x05;
        System.arraycopy(NONCE, 0, payload, 24, 16);
        assertTrue(TelegramDirectProbe.isResPq(payload, NONCE));

        byte[] otherNonce = NONCE.clone();
        otherNonce[0] = 99;
        assertFalse(TelegramDirectProbe.isResPq(payload, otherNonce));

        byte[] withAuthKey = payload.clone();
        withAuthKey[0] = 1;
        assertFalse(TelegramDirectProbe.isResPq(withAuthKey, NONCE));

        assertFalse(TelegramDirectProbe.isResPq(new byte[]{0x6c, (byte) 0xfe, (byte) 0xff, (byte) 0xff}, NONCE));
    }

    @Test
    public void rejectsHeadersThatLookLikeOtherProtocols() {
        byte[] header = new byte[64];
        Arrays.fill(header, (byte) 1);
        assertTrue(TelegramDirectProbe.isAllowedHeader(header));
        header[0] = (byte) 0xef;
        assertFalse(TelegramDirectProbe.isAllowedHeader(header));
        System.arraycopy("POST".getBytes(), 0, header, 0, 4);
        assertFalse(TelegramDirectProbe.isAllowedHeader(header));
        Arrays.fill(header, (byte) 1);
        Arrays.fill(header, 4, 8, (byte) 0);
        assertFalse(TelegramDirectProbe.isAllowedHeader(header));
    }

    /** Decrypts the header the way a datacenter does, and finds the transport tag and datacenter. */
    @Test
    public void obfuscatedHeaderCarriesTheTransportAndDatacenter() throws Exception {
        TelegramDirectProbe.Obfuscation obfuscation = new TelegramDirectProbe.Obfuscation(4);
        byte[] header = obfuscation.header;
        assertEquals(64, header.length);
        assertTrue(TelegramDirectProbe.isAllowedHeader(header));

        Cipher server = Cipher.getInstance("AES/CTR/NoPadding");
        server.init(Cipher.DECRYPT_MODE, new SecretKeySpec(Arrays.copyOfRange(header, 8, 40), "AES"),
                new IvParameterSpec(Arrays.copyOfRange(header, 40, 56)));
        byte[] decrypted = server.update(header);
        assertEquals(0xeeeeeeee, TelegramDirectProbe.readInt(decrypted, 56));
        assertEquals(4, decrypted[60]);
        assertEquals(0, decrypted[61]);

        // The stream goes on where the header left off.
        byte[] data = {42, 43, 44};
        assertArrayEquals(data, server.update(obfuscation.encrypt(data)));
    }
}
