package com.drivebridge.obd;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;

/** An explicit, numeric IPv4 endpoint for a local Wi-Fi adapter. */
record ObdEndpoint(InetAddress address, int port) {
    static ObdEndpoint parse(String host, String port) {
        String[] parts = host.trim().split("\\.", -1);
        String portText = port.trim();
        if (parts.length != 4 || !portText.matches("[0-9]{1,5}")) throw new IllegalArgumentException();
        int value = Integer.parseInt(portText);
        if (value < 1 || value > 65535) throw new IllegalArgumentException();
        byte[] bytes = new byte[4];
        for (int i = 0; i < bytes.length; i++) {
            if (!parts[i].matches("0|[1-9][0-9]{0,2}")) throw new IllegalArgumentException();
            int octet = Integer.parseInt(parts[i]);
            if (octet > 255) throw new IllegalArgumentException();
            bytes[i] = (byte) octet;
        }
        try {
            InetAddress address = InetAddress.getByAddress(bytes);
            if (!address.isSiteLocalAddress() && !address.isLinkLocalAddress()) throw new IllegalArgumentException();
            return new ObdEndpoint(address, value);
        } catch (UnknownHostException impossible) {
            throw new IllegalArgumentException(impossible);
        }
    }

    InetSocketAddress socketAddress() {
        return new InetSocketAddress(address, port);
    }
}
