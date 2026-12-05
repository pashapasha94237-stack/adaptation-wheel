package ru.pasha.adaptationwheel.analysis;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.SocketTimeoutException;
import java.net.StandardProtocolFamily;
import java.net.UnixDomainSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.SelectionKey;
import java.nio.channels.Selector;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/** Fixed, bounded HTTP exchange over the managed model's filesystem socket. */
public final class SandboxModelHttp {
    private static final int MAX_HEADERS = 8_192;
    private static final int MAX_BODY = 16_384;

    private record Response(int status, byte[] body) {}

    private SandboxModelHttp() {}

    public static int modelsStatus(Path socket, String key, Duration timeout) throws IOException, InterruptedException {
        return exchange(socket, key, "/v1/models", null, timeout).status();
    }

    static byte[] complete(Path socket, String key, byte[] payload, Duration timeout) throws IOException, InterruptedException {
        var response = exchange(socket, key, "/v1/chat/completions", payload, timeout);
        if (response.status() != 200) throw new IOException("Sandboxed model HTTP status " + response.status());
        return response.body();
    }

    private static Response exchange(Path socket, String key, String route, byte[] payload, Duration timeout)
            throws IOException, InterruptedException {
        if (key != null && !key.matches("[a-z0-9-]{36}")) throw new IllegalArgumentException("Invalid sandbox model credential");
        boolean post = payload != null;
        String header = (post ? "POST " : "GET ") + route + " HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n";
        if (key != null) header += "Authorization: Bearer " + key + "\r\n";
        if (post) header += "Content-Type: application/json\r\nContent-Length: " + payload.length + "\r\n";
        long deadline = System.nanoTime() + timeout.toNanos();
        try (var channel = SocketChannel.open(StandardProtocolFamily.UNIX); var selector = Selector.open()) {
            channel.configureBlocking(false);
            SelectionKey selection = channel.register(selector, 0);
            if (!channel.connect(UnixDomainSocketAddress.of(socket))) {
                while (!channel.finishConnect()) waitFor(selection, SelectionKey.OP_CONNECT, deadline);
            }
            write(channel, selection, ByteBuffer.wrap((header + "\r\n").getBytes(StandardCharsets.US_ASCII)), deadline);
            if (post) write(channel, selection, ByteBuffer.wrap(payload), deadline);
            return read(channel, selection, deadline);
        }
    }

    private static void write(SocketChannel channel, SelectionKey key, ByteBuffer bytes, long deadline)
            throws IOException, InterruptedException {
        while (bytes.hasRemaining()) {
            checkDeadline(deadline);
            if (channel.write(bytes) == 0) waitFor(key, SelectionKey.OP_WRITE, deadline);
        }
    }

    private static Response read(SocketChannel channel, SelectionKey key, long deadline)
            throws IOException, InterruptedException {
        var bytes = new ByteArrayOutputStream();
        var buffer = ByteBuffer.allocate(4096);
        while (true) {
            checkDeadline(deadline);
            int count = channel.read(buffer);
            if (count < 0) return parse(bytes.toByteArray());
            if (count == 0) {
                waitFor(key, SelectionKey.OP_READ, deadline);
                continue;
            }
            if (count + bytes.size() > MAX_HEADERS + MAX_BODY) throw new IOException("Sandboxed model response exceeds limit");
            bytes.write(buffer.array(), 0, count);
            buffer.clear();
        }
    }

    private static Response parse(byte[] packet) throws IOException {
        String text = new String(packet, 0, Math.min(MAX_HEADERS, packet.length), StandardCharsets.ISO_8859_1);
        int separator = text.indexOf("\r\n\r\n");
        if (separator < 0) throw new IOException("Invalid sandboxed model HTTP response");
        String[] headers = text.substring(0, separator).split("\r\n");
        String status = headers[0];
        if (!status.matches("HTTP/1\\.[01] [1-5][0-9]{2}(?: .*)?")) throw new IOException("Invalid sandboxed model HTTP status");
        int begin = separator + 4;
        int size = packet.length - begin;
        if (size > MAX_BODY) throw new IOException("Sandboxed model body exceeds limit");
        for (int i = 1; i < headers.length; i++) {
            String header = headers[i].toLowerCase(Locale.ROOT);
            if (header.startsWith("transfer-encoding:") || header.startsWith("content-length:")
                    && !header.substring("content-length:".length()).strip().equals(Integer.toString(size))) {
                throw new IOException("Unexpected sandboxed model response framing");
            }
        }
        return new Response(Integer.parseInt(status.substring(9, 12)), Arrays.copyOfRange(packet, begin, packet.length));
    }

    private static void waitFor(SelectionKey key, int operation, long deadline) throws IOException, InterruptedException {
        key.interestOps(operation);
        Selector selector = key.selector();
        while (true) {
            long remaining = checkDeadline(deadline);
            selector.select(Math.max(1, TimeUnit.NANOSECONDS.toMillis(remaining)));
            boolean ready = selector.selectedKeys().remove(key) && (key.readyOps() & operation) != 0;
            if (ready) return;
        }
    }

    private static long checkDeadline(long deadline) throws IOException, InterruptedException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedException("Sandboxed model request interrupted");
        long remaining = deadline - System.nanoTime();
        if (remaining <= 0) throw new SocketTimeoutException("Sandboxed model request timed out");
        return remaining;
    }
}
