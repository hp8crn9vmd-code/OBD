package com.drivebridge.obd;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.IpPrefix;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.Socket;

final class ObdWifi {
    static final class NoAdapterNetwork extends IOException {}

    static void connect(Context context, Socket socket, ObdEndpoint endpoint) throws IOException {
        ConnectivityManager manager = context.getSystemService(ConnectivityManager.class);
        if (manager == null) throw new NoAdapterNetwork();
        Network match = null;
        boolean ambiguous = false;
        int best = -1;
        for (Network network : manager.getAllNetworks()) {
            NetworkCapabilities capabilities = manager.getNetworkCapabilities(network);
            if (capabilities == null || !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                    || !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)) continue;
            LinkProperties links = manager.getLinkProperties(network);
            if (links == null) continue;
            int length = longestMatch(links, endpoint.address());
            if (length > best) {
                best = length;
                match = network;
                ambiguous = false;
            } else if (length >= 0 && length == best) {
                ambiguous = true;
            }
        }
        if (match == null || ambiguous) throw new NoAdapterNetwork();
        match.bindSocket(socket);
        socket.connect(endpoint.socketAddress(), 4000);
        socket.setTcpNoDelay(true);
    }

    private static int longestMatch(LinkProperties links, InetAddress target) {
        int best = -1;
        for (LinkAddress link : links.getLinkAddresses()) {
            if (!(link.getAddress() instanceof Inet4Address) || link.getAddress().equals(target)) continue;
            int length = link.getPrefixLength();
            if (length > best && length > 0 && new IpPrefix(link.getAddress(), length).contains(target)) best = length;
        }
        return best;
    }
}
