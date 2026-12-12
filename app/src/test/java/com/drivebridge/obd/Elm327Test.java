package com.drivebridge.obd;

import org.junit.Test;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

public class Elm327Test {
    @Test public void decodesFourReadingsFromEchoedAndFormattedReplies() throws Exception {
        try (var adapter = new Adapter("SEARCHING...\r41 00 08 18 80 00", List.of(
                new Exchange("010D", "01 0D\r41 0D 28\r410D28"),
                new Exchange("010C", "410c1af8"),
                new Exchange("0105", "41 05 7B"),
                new Exchange("0111", "41 11 80")))) {
            Elm327 elm = new Elm327(adapter.client);
            elm.initialize();
            assertEquals(Map.of(Elm327.Sensor.SPEED, 40.0, Elm327.Sensor.RPM, 1726.0,
                    Elm327.Sensor.COOLANT, 83.0, Elm327.Sensor.THROTTLE, 128 * 100.0 / 255), elm.sample());
            adapter.assertScriptFinished();
        }
    }

    @Test public void skipsUnsupportedPidsAndPreservesARealZero() throws Exception {
        try (var adapter = new Adapter("41 00 00 08 00 00", List.of(new Exchange("010D", "410D00")))) {
            Elm327 elm = new Elm327(adapter.client);
            elm.initialize();
            assertEquals(Map.of(Elm327.Sensor.SPEED, 0.0), elm.sample());
            adapter.assertScriptFinished();
        }
    }

    @Test public void discardsConflictingWrongAndMalformedValuesOnTheNextCycle() throws Exception {
        try (var adapter = new Adapter("41 00 08 18 80 00", List.of(
                new Exchange("010D", "410D28"), new Exchange("010C", "410C1AF8"),
                new Exchange("0105", "41057B"), new Exchange("0111", "411180"),
                new Exchange("010D", "410D00\r410D28"), new Exchange("010C", "410C7G00"),
                new Exchange("0105", "411110"), new Exchange("0111", "NO DATA")))) {
            Elm327 elm = new Elm327(adapter.client);
            elm.initialize();
            assertEquals(4, elm.sample().size());
            assertTrue(elm.sample().isEmpty());
            adapter.assertScriptFinished();
        }
    }

    @Test public void treatsMissingCapabilityMapAsNoEcuData() throws Exception {
        try (var adapter = new Adapter("NO DATA", List.of())) {
            assertThrows(Elm327.NoEcuData.class, () -> new Elm327(adapter.client).initialize());
            adapter.assertScriptFinished();
        }
    }

    @Test public void detectsEcuFailureAndSocketClosure() throws Exception {
        try (var adapter = new Adapter("410000080000", List.of(new Exchange("010D", "UNABLE TO CONNECT")))) {
            Elm327 elm = new Elm327(adapter.client);
            elm.initialize();
            assertThrows(Elm327.NoEcuData.class, elm::sample);
            adapter.assertScriptFinished();
        }
        try (var adapter = new Adapter("410000080000", List.of(new Exchange("010D", null)))) {
            Elm327 elm = new Elm327(adapter.client);
            elm.initialize();
            assertThrows(IOException.class, elm::sample);
            adapter.assertScriptFinished();
        }
    }

    @Test public void boundsAReplyWithoutAPrompt() throws Exception {
        try (var adapter = new Adapter("410000080000", List.of(new Exchange("010D", "Z".repeat(4096))))) {
            Elm327 elm = new Elm327(adapter.client);
            elm.initialize();
            IOException error = assertThrows(IOException.class, elm::sample);
            assertEquals("Adapter reply too large", error.getMessage());
            adapter.assertScriptFinished();
        }
    }

    @Test public void endpointRequiresAnExplicitLocalAddressAndPort() {
        assertEquals("192.168.0.10", ObdEndpoint.parse(" 192.168.0.10 ", "35000").address().getHostAddress());
        assertEquals(1, ObdEndpoint.parse("10.0.2.2", "1").port());
        assertEquals(65535, ObdEndpoint.parse("169.254.1.2", "65535").port());
        for (String host : List.of("localhost", "1.1.1.1", "127.0.0.1", "192.168.0.256", "192.168.00.1", "::1")) {
            assertThrows(IllegalArgumentException.class, () -> ObdEndpoint.parse(host, "35000"));
        }
        for (String port : List.of("", "-1", "0", "65536")) {
            assertThrows(IllegalArgumentException.class, () -> ObdEndpoint.parse("192.168.0.10", port));
        }
    }

    private record Exchange(String request, String reply) {}

    private static final class Adapter implements AutoCloseable {
        private final ServerSocket server;
        private final FutureTask<Void> script;
        private final Socket client;

        Adapter(String capabilityReply, List<Exchange> polls) throws IOException {
            InetAddress loopback = InetAddress.getLoopbackAddress();
            server = new ServerSocket(0, 1, loopback);
            List<Exchange> exchanges = new ArrayList<>();
            exchanges.add(new Exchange("ATZ", "ELM327 v1.5"));
            for (String setting : List.of("ATE0", "ATL0", "ATS1", "ATH0", "ATSP0")) {
                exchanges.add(new Exchange(setting, setting + "\rOK"));
            }
            exchanges.add(new Exchange("0100", capabilityReply));
            exchanges.addAll(polls);
            script = new FutureTask<>(() -> {
                try (Socket socket = server.accept()) {
                    socket.setSoTimeout(3000);
                    var reader = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII));
                    for (Exchange exchange : exchanges) {
                        assertEquals(exchange.request(), reader.readLine());
                        if (exchange.reply() == null) break;
                        socket.getOutputStream().write((exchange.reply() + "\r>").getBytes(StandardCharsets.US_ASCII));
                    }
                }
                return null;
            });
            new Thread(script, "fixture-obd-adapter").start();
            client = new Socket(loopback, server.getLocalPort());
        }

        void assertScriptFinished() throws Exception { script.get(3, TimeUnit.SECONDS); }

        @Override public void close() throws IOException {
            try { client.close(); } finally { server.close(); }
        }
    }
}
