package com.drivebridge.obd;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/** Fixed SAE J1979 current-data queries over an ELM327 serial stream. */
final class Elm327 {
    enum Sensor {
        SPEED(0x0D, 1), RPM(0x0C, 2), COOLANT(0x05, 1), THROTTLE(0x11, 1);

        final int pid;
        final int bytes;

        Sensor(int pid, int bytes) {
            this.pid = pid;
            this.bytes = bytes;
        }

        double decode(byte[] payload) {
            int first = Byte.toUnsignedInt(payload[0]);
            return switch (this) {
                case SPEED -> first;
                case RPM -> (first * 256 + Byte.toUnsignedInt(payload[1])) / 4.0;
                case COOLANT -> first - 40.0;
                case THROTTLE -> first * 100.0 / 255;
            };
        }
    }

    static final class NoEcuData extends IOException {}

    private static final int POLL_TIMEOUT_MS = 2500;
    private static final int MAX_REPLY = 4096;
    private static final Pattern SPACES = Pattern.compile("[ \\t]+");
    private static final Pattern HEX_LINE = Pattern.compile("[0-9A-F]+");
    private final Socket socket;
    private final BufferedInputStream input;
    private final EnumSet<Sensor> supported = EnumSet.noneOf(Sensor.class);

    Elm327(Socket socket) throws IOException {
        this.socket = socket;
        this.input = new BufferedInputStream(socket.getInputStream());
    }

    void initialize() throws IOException {
        supported.clear();
        if (lines(command("ATZ", 4000), "ATZ").isEmpty()) throw new IOException("Empty adapter banner");
        for (String setting : List.of("ATE0", "ATL0", "ATS1", "ATH0", "ATSP0")) {
            if (!lines(command(setting, POLL_TIMEOUT_MS), setting).equals(List.of("OK"))) {
                throw new IOException("Adapter rejected serial setup");
            }
        }
        List<byte[]> masks = payloads(command("0100", 8000), 0, 4);
        for (Sensor sensor : Sensor.values()) {
            int bit = sensor.pid - 1;
            int flag = 0x80 >>> (bit % 8);
            if (masks.stream().anyMatch(mask -> (mask[bit / 8] & flag) != 0)) supported.add(sensor);
        }
        if (supported.isEmpty()) throw new NoEcuData();
    }

    Map<Sensor, Double> sample() throws IOException {
        Map<Sensor, Double> values = new EnumMap<>(Sensor.class);
        for (Sensor sensor : supported) {
            String query = "01" + pidHex(sensor.pid);
            List<byte[]> replies = payloads(command(query, POLL_TIMEOUT_MS), sensor.pid, sensor.bytes);
            if (replies.isEmpty()) continue;
            double first = sensor.decode(replies.get(0));
            if (replies.stream().allMatch(reply -> sensor.decode(reply) == first)) values.put(sensor, first);
        }
        return values;
    }

    private String command(String request, int timeoutMs) throws IOException {
        socket.getOutputStream().write((request + "\r").getBytes(StandardCharsets.US_ASCII));
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        StringBuilder reply = new StringBuilder();
        while (reply.length() < MAX_REPLY) {
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0) throw new SocketTimeoutException("Adapter reply deadline exceeded");
            socket.setSoTimeout((int) Math.max(1, TimeUnit.NANOSECONDS.toMillis(remaining)));
            int next = input.read();
            if (next == '>') return reply.toString();
            if (next < 0) throw new IOException("Adapter closed the connection");
            if (next > 127) throw new IOException("Adapter sent a non-ASCII reply");
            reply.append((char) next);
        }
        throw new IOException("Adapter reply too large");
    }

    private static List<byte[]> payloads(String reply, int pid, int size) throws IOException {
        String suffix = pidHex(pid);
        List<byte[]> values = new ArrayList<>();
        for (String line : lines(reply, "01" + suffix)) {
            if (line.startsWith("SEARCHING...")) line = line.substring("SEARCHING...".length()).trim();
            if (line.startsWith("UNABLE TO CONNECT") || line.equals("STOPPED")
                    || line.equals("CAN ERROR") || (line.startsWith("BUS INIT") && line.endsWith("ERROR"))) {
                throw new NoEcuData();
            }
            String compact = SPACES.matcher(line).replaceAll("");
            if (compact.startsWith("41" + suffix) && compact.length() == 4 + size * 2
                    && HEX_LINE.matcher(compact).matches()) {
                byte[] payload = new byte[size];
                for (int i = 0; i < size; i++) {
                    int offset = 4 + i * 2;
                    payload[i] = (byte) Integer.parseInt(compact.substring(offset, offset + 2), 16);
                }
                values.add(payload);
            }
        }
        return values;
    }

    private static List<String> lines(String reply, String request) {
        List<String> result = new ArrayList<>();
        for (String line : reply.toUpperCase(Locale.ROOT).split("[\\r\\n]+")) {
            String trimmed = line.trim();
            if (!trimmed.isEmpty() && !SPACES.matcher(trimmed).replaceAll("").equals(request)) result.add(trimmed);
        }
        return result;
    }

    private static String pidHex(int pid) {
        return String.format(Locale.ROOT, "%02X", pid);
    }
}
