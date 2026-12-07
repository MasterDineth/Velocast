import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Zero-dependency JDK 17 Protocol v2 AEAD client for VeloCast soak and connect/disconnect cycling.
 * Reads the 64-char hex secret from stdin (--secret-stdin) and zeroizes key material on exit.
 */
public final class VeloCastCycleClient {
    private static final int MAGIC_VLC2 = 0x564C4332;
    private static final int PROTOCOL_VERSION = 2;
    private static final int FEATURE_SECURE_CHANNEL = 1 << 5;
    private static final int NONCE_SIZE = 16;
    private static final int SECRET_SIZE = 32;
    private static final int PROOF_SIZE = 32;
    private static final int FRAME_HEADER_SIZE = 24;
    private static final int CONTROL_PACKET_SIZE = 16;
    private static final int AEAD_HEADER_SIZE = 16;
    private static final int AEAD_TAG_SIZE = 16;
    private static final int AEAD_NONCE_SIZE = 12;

    private static final int MSG_HELLO = 0x01;
    private static final int MSG_SERVER_HELLO = 0x02;
    private static final int MSG_AUTH_PROOF = 0x03;
    private static final int MSG_BYE = 0x04;
    private static final int MSG_PING = 0x05;
    private static final int MSG_PONG = 0x06;
    private static final int RECORD_DATA = 0x01;
    private static final int RECORD_REKEY = 0x02;

    private static final byte[] CLIENT_LABEL = "VLC2 client proof".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] SERVER_LABEL = "VLC2 server proof".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] INFO_AUTH = "VLC2-v2-handshake-auth".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] INFO_C2S = "VLC2-v2-c2s-key".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] INFO_S2C = "VLC2-v2-s2c-key".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] INFO_REKEY_S2C = "VLC2-v2-rekey-s2c".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] C2S_PREFIX = new byte[] {'C', '2', 'S', 0};
    private static final byte[] S2C_PREFIX = new byte[] {'S', '2', 'C', 0};

    private VeloCastCycleClient() {}

    public static void main(String[] args) throws Exception {
        String host = "127.0.0.1";
        int port = 27183;
        int cycles = 1;
        long durationSeconds = 0L;
        int timeoutMs = 5000;
        boolean secretFromStdin = false;

        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--host" -> host = args[++i];
                case "--port" -> port = Integer.parseInt(args[++i]);
                case "--cycles" -> cycles = Integer.parseInt(args[++i]);
                case "--duration-seconds" -> durationSeconds = Long.parseLong(args[++i]);
                case "--timeout-ms" -> timeoutMs = Integer.parseInt(args[++i]);
                case "--secret-stdin" -> secretFromStdin = true;
                case "--help", "-h" -> {
                    printUsage();
                    return;
                }
                default -> throw new IllegalArgumentException("Unknown flag: " + args[i]);
            }
        }

        if (!secretFromStdin) {
            throw new IllegalArgumentException("--secret-stdin is required (never pass secrets in argv)");
        }
        byte[] secret = readHexSecretFromStdin();
        SecureRandom rng = new SecureRandom();
        try {
            if (durationSeconds > 0L) {
                runSustainedStream(host, port, secret, durationSeconds, timeoutMs, rng);
            } else {
                runCycleLoop(host, port, secret, cycles, timeoutMs, rng);
            }
        } finally {
            Arrays.fill(secret, (byte) 0);
        }
    }

    private static void printUsage() {
        System.out.println(
            "Usage: java VeloCastCycleClient.java --secret-stdin [--host 127.0.0.1] " +
                "[--port 27183] [--cycles 500] [--duration-seconds 0] [--timeout-ms 5000]"
        );
    }

    private static void runCycleLoop(
        String host,
        int port,
        byte[] secret,
        int cycles,
        int timeoutMs,
        SecureRandom rng
    ) throws Exception {
        long startNs = System.nanoTime();
        for (int cycle = 1; cycle <= cycles; cycle++) {
            try (SessionConn conn = SessionConn.connectAndAuthenticate(host, port, secret, timeoutMs, rng)) {
                conn.sendPing(cycle);
                conn.awaitPong(cycle);
                conn.sendBye();
            }
            if (cycle % 25 == 0 || cycle == cycles) {
                long elapsedMs = (System.nanoTime() - startNs) / 1_000_000L;
                System.out.printf("cycle=%d/%d elapsed_ms=%d%n", cycle, cycles, elapsedMs);
            }
        }
    }

    private static void runSustainedStream(
        String host,
        int port,
        byte[] secret,
        long durationSeconds,
        int timeoutMs,
        SecureRandom rng
    ) throws Exception {
        long deadlineMs = System.currentTimeMillis() + durationSeconds * 1000L;
        long nextPingMs = System.currentTimeMillis();
        int token = 1;
        long frames = 0L;
        try (SessionConn conn = SessionConn.connectAndAuthenticate(host, port, secret, timeoutMs, rng)) {
            while (System.currentTimeMillis() < deadlineMs) {
                long now = System.currentTimeMillis();
                if (now >= nextPingMs) {
                    conn.sendPing(token++);
                    nextPingMs = now + 2000L;
                }
                int msgType = conn.readOneSessionFrameType();
                if (msgType < 0) {
                    throw new EOFException("Server closed stream unexpectedly during soak");
                }
                frames++;
            }
            conn.sendBye();
        }
        System.out.printf("soak_complete duration_s=%d frames_received=%d%n", durationSeconds, frames);
    }

    private static byte[] readHexSecretFromStdin() throws IOException {
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        int b;
        while ((b = System.in.read()) != -1) {
            if (b == '\n' || b == '\r') break;
            raw.write(b);
        }
        byte[] ascii = raw.toByteArray();
        try {
            String hex = new String(ascii, StandardCharsets.US_ASCII).trim();
            if (hex.length() != SECRET_SIZE * 2) {
                throw new IllegalArgumentException("Expected 64 hex chars on stdin, got " + hex.length());
            }
            byte[] out = new byte[SECRET_SIZE];
            for (int i = 0; i < SECRET_SIZE; i++) {
                int hi = Character.digit(hex.charAt(i * 2), 16);
                int lo = Character.digit(hex.charAt(i * 2 + 1), 16);
                if (hi < 0 || lo < 0) {
                    throw new IllegalArgumentException("Invalid hex secret character");
                }
                out[i] = (byte) ((hi << 4) | lo);
            }
            return out;
        } finally {
            Arrays.fill(ascii, (byte) 0);
        }
    }

    private static byte[] hkdfExtract(byte[] salt, byte[] ikm) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(salt, "HmacSHA256"));
        return mac.doFinal(ikm);
    }

    private static byte[] hkdfExpand(byte[] prk, byte[] info, int length) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(prk, "HmacSHA256"));
        byte[] out = new byte[length];
        byte[] prev = new byte[0];
        int generated = 0;
        int block = 1;
        while (generated < length) {
            mac.reset();
            if (prev.length > 0) mac.update(prev);
            if (info.length > 0) mac.update(info);
            mac.update((byte) block);
            byte[] next = mac.doFinal();
            Arrays.fill(prev, (byte) 0);
            prev = next;
            int copy = Math.min(32, length - generated);
            System.arraycopy(next, 0, out, generated, copy);
            generated += copy;
            block++;
        }
        Arrays.fill(prev, (byte) 0);
        return out;
    }

    private static byte[] hkdfDerive(byte[] ikm, byte[] salt, byte[] info, int len)
        throws GeneralSecurityException {
        byte[] prk = hkdfExtract(salt, ikm);
        try {
            return hkdfExpand(prk, info, len);
        } finally {
            Arrays.fill(prk, (byte) 0);
        }
    }

    private static byte[] computeProof(byte[] authKey, byte[] label, byte[] helloPayload, byte[] serverHelloPayload)
        throws GeneralSecurityException {
        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        sha.update(label);
        sha.update(helloPayload);
        sha.update(serverHelloPayload);
        byte[] transcriptHash = sha.digest();
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(authKey, "HmacSHA256"));
        return mac.doFinal(transcriptHash);
    }

    private static final class SessionConn implements AutoCloseable {
        private final Socket socket;
        private final InputStream in;
        private final OutputStream out;
        private byte[] c2sKey;
        private byte[] s2cKey;
        private long c2sCounter = 0L;
        private long s2cCounter = 0L;
        private int s2cEpoch = 0;
        private int nextSeq = 0;

        private SessionConn(Socket socket, byte[] c2sKey, byte[] s2cKey) throws IOException {
            this.socket = socket;
            this.in = socket.getInputStream();
            this.out = socket.getOutputStream();
            this.c2sKey = c2sKey;
            this.s2cKey = s2cKey;
        }

        static SessionConn connectAndAuthenticate(
            String host,
            int port,
            byte[] secret,
            int timeoutMs,
            SecureRandom rng
        ) throws Exception {
            Socket socket = new Socket();
            socket.setTcpNoDelay(true);
            socket.setSoTimeout(timeoutMs);
            socket.connect(new InetSocketAddress(host, port), timeoutMs);
            try {
                InputStream in = socket.getInputStream();
                OutputStream out = socket.getOutputStream();

                byte[] clientNonce = new byte[NONCE_SIZE];
                rng.nextBytes(clientNonce);
                byte[] helloPayload = ByteBuffer.allocate(26)
                    .putInt(MAGIC_VLC2)
                    .putShort((short) PROTOCOL_VERSION)
                    .putInt(FEATURE_SECURE_CHANNEL)
                    .put(clientNonce)
                    .array();
                writePlainControl(out, MSG_HELLO, 0, helloPayload.length, helloPayload);

                byte[] shHeader = readExact(in, FRAME_HEADER_SIZE);
                int shType = shHeader[0] & 0xFF;
                int shLen = ByteBuffer.wrap(shHeader, 4, 4).getInt();
                if (shType != MSG_SERVER_HELLO || shLen != 22) {
                    throw new IOException("Expected SERVER_HELLO (22B), got type=" + shType + " len=" + shLen);
                }
                byte[] shPayload = readExact(in, shLen);
                int serverVersion = ByteBuffer.wrap(shPayload, 0, 2).getShort() & 0xFFFF;
                int serverCaps = ByteBuffer.wrap(shPayload, 2, 4).getInt();
                if (serverVersion < PROTOCOL_VERSION || (serverCaps & FEATURE_SECURE_CHANNEL) == 0) {
                    throw new IOException("Server failed SECURE_CHANNEL or version negotiation");
                }
                byte[] serverNonce = Arrays.copyOfRange(shPayload, 6, 22);

                byte[] salt = new byte[NONCE_SIZE * 2];
                System.arraycopy(clientNonce, 0, salt, 0, NONCE_SIZE);
                System.arraycopy(serverNonce, 0, salt, NONCE_SIZE, NONCE_SIZE);
                byte[] authKey = hkdfDerive(secret, salt, INFO_AUTH, SECRET_SIZE);
                byte[] clientProof;
                byte[] expectedServerProof;
                try {
                    clientProof = computeProof(authKey, CLIENT_LABEL, helloPayload, shPayload);
                    expectedServerProof = computeProof(authKey, SERVER_LABEL, helloPayload, shPayload);
                } finally {
                    Arrays.fill(authKey, (byte) 0);
                }

                writePlainControl(out, MSG_AUTH_PROOF, 1, PROOF_SIZE, clientProof);

                byte[] spHeader = readExact(in, FRAME_HEADER_SIZE);
                int spType = spHeader[0] & 0xFF;
                int spLen = ByteBuffer.wrap(spHeader, 4, 4).getInt();
                if (spType != MSG_AUTH_PROOF || spLen != PROOF_SIZE) {
                    throw new IOException("Expected server AUTH_PROOF, got type=" + spType + " len=" + spLen);
                }
                byte[] serverProof = readExact(in, spLen);
                if (!MessageDigest.isEqual(expectedServerProof, serverProof)) {
                    throw new IOException("Server AUTH_PROOF verification failed");
                }

                byte[] prk = hkdfExtract(salt, secret);
                byte[] c2sKey;
                byte[] s2cKey;
                try {
                    c2sKey = hkdfExpand(prk, INFO_C2S, SECRET_SIZE);
                    s2cKey = hkdfExpand(prk, INFO_S2C, SECRET_SIZE);
                } finally {
                    Arrays.fill(prk, (byte) 0);
                }
                SessionConn conn = new SessionConn(socket, c2sKey, s2cKey);
                conn.nextSeq = 2;
                return conn;
            } catch (Exception e) {
                socket.close();
                throw e;
            }
        }

        void sendPing(int token) throws Exception {
            sendEncryptedControl(MSG_PING, token);
        }

        void sendBye() throws Exception {
            sendEncryptedControl(MSG_BYE, 0);
        }

        void awaitPong(int expectedToken) throws Exception {
            while (true) {
                byte[] frame = readEncryptedFrame();
                if (frame == null) {
                    throw new EOFException("EOF before PONG");
                }
                int type = frame[0] & 0xFF;
                if (type == MSG_PONG) {
                    int token = ByteBuffer.wrap(frame, FRAME_HEADER_SIZE, 4).getInt();
                    if (token == expectedToken) return;
                }
            }
        }

        int readOneSessionFrameType() throws Exception {
            byte[] frame = readEncryptedFrame();
            if (frame == null) return -1;
            return frame[0] & 0xFF;
        }

        private void sendEncryptedControl(int type, int param) throws Exception {
            byte[] plain = ByteBuffer.allocate(CONTROL_PACKET_SIZE)
                .put((byte) type)
                .put((byte) 0)
                .putShort((short) (nextSeq++ & 0xFFFF))
                .putInt(param)
                .putFloat(0f)
                .putFloat(0f)
                .array();
            byte[] aad = ByteBuffer.allocate(AEAD_HEADER_SIZE)
                .put((byte) RECORD_DATA)
                .put((byte) 0)
                .putShort((short) 0)
                .putLong(c2sCounter)
                .putInt(plain.length)
                .array();
            byte[] nonce = ByteBuffer.allocate(AEAD_NONCE_SIZE)
                .put(C2S_PREFIX)
                .putLong(c2sCounter)
                .array();
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(c2sKey, "AES"), new GCMParameterSpec(128, nonce));
            cipher.updateAAD(aad);
            byte[] sealed = cipher.doFinal(plain);
            c2sCounter++;
            out.write(aad);
            out.write(sealed);
            out.flush();
        }

        private byte[] readEncryptedFrame() throws Exception {
            while (true) {
                byte[] aad = readExactOrNull(in, AEAD_HEADER_SIZE);
                if (aad == null) return null;
                ByteBuffer bb = ByteBuffer.wrap(aad);
                int recType = bb.get() & 0xFF;
                bb.get();
                int epoch = bb.getShort() & 0xFFFF;
                long counter = bb.getLong();
                int plainLen = bb.getInt();
                if (epoch != s2cEpoch || counter != s2cCounter) {
                    throw new IOException("AEAD ordering violation: epoch=" + epoch + " counter=" + counter);
                }
                byte[] body = readExact(in, plainLen + AEAD_TAG_SIZE);
                byte[] nonce = ByteBuffer.allocate(AEAD_NONCE_SIZE)
                    .put(S2C_PREFIX)
                    .putLong(counter)
                    .array();
                Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
                cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(s2cKey, "AES"), new GCMParameterSpec(128, nonce));
                cipher.updateAAD(aad);
                byte[] plain = cipher.doFinal(body);
                s2cCounter++;
                if (recType == RECORD_REKEY) {
                    byte[] nextSalt = ByteBuffer.allocate(2).putShort((short) (s2cEpoch + 1)).array();
                    byte[] nextKey = hkdfDerive(s2cKey, nextSalt, INFO_REKEY_S2C, SECRET_SIZE);
                    Arrays.fill(s2cKey, (byte) 0);
                    s2cKey = nextKey;
                    s2cEpoch++;
                    s2cCounter = 0L;
                } else {
                    return plain;
                }
            }
        }

        private static void writePlainControl(OutputStream out, int type, int seq, int param, byte[] payload)
            throws IOException {
            byte[] hdr = ByteBuffer.allocate(CONTROL_PACKET_SIZE)
                .put((byte) type)
                .put((byte) 0)
                .putShort((short) seq)
                .putInt(param)
                .putFloat(0f)
                .putFloat(0f)
                .array();
            out.write(hdr);
            if (payload.length > 0) out.write(payload);
            out.flush();
        }

        private static byte[] readExact(InputStream in, int len) throws IOException {
            byte[] buf = readExactOrNull(in, len);
            if (buf == null) throw new EOFException("Unexpected EOF");
            return buf;
        }

        private static byte[] readExactOrNull(InputStream in, int len) throws IOException {
            byte[] buf = new byte[len];
            int off = 0;
            while (off < len) {
                int n = in.read(buf, off, len - off);
                if (n < 0) {
                    if (off == 0) return null;
                    throw new EOFException("Truncated read (" + off + "/" + len + ")");
                }
                off += n;
            }
            return buf;
        }

        @Override
        public void close() throws IOException {
            Arrays.fill(c2sKey, (byte) 0);
            Arrays.fill(s2cKey, (byte) 0);
            socket.close();
        }
    }
}
