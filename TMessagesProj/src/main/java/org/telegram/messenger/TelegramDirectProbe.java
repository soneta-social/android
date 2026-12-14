package org.telegram.messenger;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Tells whether Telegram's datacenters answer without a proxy, without touching the connection
 * tgnet is using: {@link ProxyFallbackController} runs it before giving up a fallback proxy.
 *
 * <p>It sends an unauthorized req_pq_multi over the obfuscated intermediate transport, the way tgnet
 * reaches a datacenter, and waits for the matching resPQ. Blocking that rejects such traffic makes
 * the probe fail, which only keeps the proxy a while longer.
 *
 * <p>Blocking I/O: call it off the main thread. Pure Java, so that it can be unit tested.
 */
public final class TelegramDirectProbe {

    /** Production datacenters 2, 4 and 1 (tgnet's defaults), tried in this order. */
    private static final String[] ADDRESSES = {"149.154.167.51", "149.154.167.91", "149.154.175.50"};
    private static final int[] DC_IDS = {2, 4, 1};
    private static final int PORT = 443;
    private static final int TIMEOUT_MS = 5000;

    private static final int REQ_PQ_MULTI = 0xbe7e8ef1;
    private static final int RES_PQ = 0x05162463;

    private static final SecureRandom random = new SecureRandom();

    private TelegramDirectProbe() {
    }

    /** True if any of the datacenters answers. */
    public static boolean isReachable() {
        for (int i = 0; i < ADDRESSES.length; i++) {
            if (probe(ADDRESSES[i], DC_IDS[i])) {
                return true;
            }
        }
        return false;
    }

    static boolean probe(String address, int dcId) {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(address, PORT), TIMEOUT_MS);
            socket.setSoTimeout(TIMEOUT_MS);
            Obfuscation obfuscation = new Obfuscation(dcId);
            byte[] nonce = new byte[16];
            random.nextBytes(nonce);

            OutputStream out = socket.getOutputStream();
            out.write(obfuscation.header);
            out.write(obfuscation.encrypt(packet(reqPqMulti(nonce, System.currentTimeMillis()))));
            out.flush();

            InputStream in = socket.getInputStream();
            byte[] length = obfuscation.decrypt(readFully(in, 4));
            int size = readInt(length, 0);
            if (size < 40 || size > 4096) {
                return false;
            }
            return isResPq(obfuscation.decrypt(readFully(in, size)), nonce);
        } catch (IOException | GeneralSecurityException | RuntimeException e) {
            return false;
        }
    }

    /** An unencrypted MTProto message carrying req_pq_multi. */
    static byte[] reqPqMulti(byte[] nonce, long timeMillis) {
        byte[] message = new byte[40];
        // auth_key_id stays 0; message_id is the Unix time shifted by 32, so divisible by 4.
        writeLong(message, 8, (timeMillis / 1000L) << 32);
        writeInt(message, 16, 20);
        writeInt(message, 20, REQ_PQ_MULTI);
        System.arraycopy(nonce, 0, message, 24, 16);
        return message;
    }

    /** The intermediate transport's framing: a little-endian length, then the payload. */
    static byte[] packet(byte[] payload) {
        byte[] packet = new byte[4 + payload.length];
        writeInt(packet, 0, payload.length);
        System.arraycopy(payload, 0, packet, 4, payload.length);
        return packet;
    }

    /** True if the payload is an unencrypted resPQ answering this nonce. */
    static boolean isResPq(byte[] payload, byte[] nonce) {
        if (payload.length < 40) {
            return false;
        }
        for (int i = 0; i < 8; i++) {
            if (payload[i] != 0) {
                return false;
            }
        }
        return readInt(payload, 20) == RES_PQ && Arrays.equals(Arrays.copyOfRange(payload, 24, 40), nonce);
    }

    /** The obfuscated2 transport: a random header that seeds AES-CTR in each direction. */
    static final class Obfuscation {
        final byte[] header;
        private final Cipher encryptor;
        private final Cipher decryptor;

        Obfuscation(int dcId) throws GeneralSecurityException {
            byte[] init = new byte[64];
            do {
                random.nextBytes(init);
            } while (!isAllowedHeader(init));
            // The intermediate transport's tag, then the datacenter.
            Arrays.fill(init, 56, 60, (byte) 0xee);
            init[60] = (byte) dcId;
            init[61] = (byte) (dcId >> 8);

            byte[] reversed = new byte[48];
            for (int i = 0; i < 48; i++) {
                reversed[i] = init[55 - i];
            }
            encryptor = aesCtr(Arrays.copyOfRange(init, 8, 40), Arrays.copyOfRange(init, 40, 56));
            decryptor = aesCtr(Arrays.copyOfRange(reversed, 0, 32), Arrays.copyOfRange(reversed, 32, 48));

            byte[] encrypted = encryptor.update(init);
            header = init.clone();
            System.arraycopy(encrypted, 56, header, 56, 8);
        }

        byte[] encrypt(byte[] data) {
            return encryptor.update(data);
        }

        byte[] decrypt(byte[] data) {
            return decryptor.update(data);
        }

        private static Cipher aesCtr(byte[] key, byte[] iv) throws GeneralSecurityException {
            Cipher cipher = Cipher.getInstance("AES/CTR/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
            return cipher;
        }
    }

    /** A header must not look like another transport or protocol, as the MTProto docs require. */
    static boolean isAllowedHeader(byte[] init) {
        int first = readInt(init, 0);
        int second = readInt(init, 4);
        return (init[0] & 0xff) != 0xef
                && first != 0x44414548 // HEAD
                && first != 0x54534f50 // POST
                && first != 0x20544547 // GET
                && first != 0x4954504f // OPTI
                && first != 0x02010316 // TLS
                && first != 0xdddddddd
                && first != 0xeeeeeeee
                && second != 0;
    }

    private static byte[] readFully(InputStream in, int length) throws IOException {
        byte[] data = new byte[length];
        int offset = 0;
        while (offset < length) {
            int read = in.read(data, offset, length - offset);
            if (read < 0) {
                throw new IOException("closed");
            }
            offset += read;
        }
        return data;
    }

    static int readInt(byte[] data, int offset) {
        return (data[offset] & 0xff) | (data[offset + 1] & 0xff) << 8 | (data[offset + 2] & 0xff) << 16 | (data[offset + 3] & 0xff) << 24;
    }

    private static void writeInt(byte[] data, int offset, int value) {
        for (int i = 0; i < 4; i++) {
            data[offset + i] = (byte) (value >> (8 * i));
        }
    }

    private static void writeLong(byte[] data, int offset, long value) {
        for (int i = 0; i < 8; i++) {
            data[offset + i] = (byte) (value >> (8 * i));
        }
    }
}
