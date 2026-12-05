package io.curiousfixes.testbranch.postgres;

import java.io.*;
import java.time.Instant;
import java.util.*;
import java.util.function.Consumer;

/** Records only SSL/GSS request types and their one-byte replies, never startup/authentication payloads. */
final class NegotiationCapture {
    private final byte[] header = new byte[8];
    private int position;
    private int pending;
    private boolean finished;
    private final Map<String, String> replies = new LinkedHashMap<>();
    private final Consumer<Map<String, String>> unexpected;
    NegotiationCapture(Consumer<Map<String, String>> unexpected) { this.unexpected = unexpected; }
    private synchronized void written(int value) {
        if (finished || pending != 0 || position == 8) return;
        header[position++] = (byte) value;
        if (position == 8) {
            if (header[0] == 0 && header[1] == 0 && header[2] == 0 && header[3] == 8
                    && header[4] == 4 && header[5] == (byte) 210 && header[6] == 22
                    && (header[7] == 47 || header[7] == 48)) pending = header[7];
            else finished = true;
        }
    }
    private synchronized void received(int value) {
        if (pending == 0 || value < 0) return;
        String request = pending == 47 ? "SSLRequest" : "GSSENCRequest";
        replies.put(request + ".responseByte", Integer.toString(value));
        replies.put(request + ".observedAt", Instant.now().toString());
        boolean expected = value == 'E' || value == 'N' || value == (pending == 47 ? 'S' : 'G');
        if (!expected) unexpected.accept(Map.copyOf(replies));
        finished = value != 'N'; pending = 0; position = 0;
    }
    InputStream input(InputStream input) {
        return new FilterInputStream(input) {
            @Override public int read() throws IOException { int value = in.read(); received(value); return value; }
            @Override public int read(byte[] bytes, int offset, int length) throws IOException {
                int count = in.read(bytes, offset, length); if (count > 0) received(Byte.toUnsignedInt(bytes[offset])); return count;
            }
        };
    }
    OutputStream output(OutputStream output) {
        return new FilterOutputStream(output) {
            @Override public void write(int value) throws IOException { out.write(value); written(value); }
            @Override public void write(byte[] bytes, int offset, int length) throws IOException {
                out.write(bytes, offset, length); for (int n = 0; n < Math.min(length, 8); n++) written(bytes[offset + n]);
            }
        };
    }
    synchronized Map<String, String> snapshot() { return Map.copyOf(replies); }
}
