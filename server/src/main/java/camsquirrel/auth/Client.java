package camsquirrel.auth;

import io.micronaut.http.HttpRequest;

import java.net.InetAddress;
import java.util.List;

/** Where a request comes from. Only a proxy on this computer, such as the Vite server, can speak for others. */
final class Client {
    /** 0.0.0.0: not this computer. */
    private static final InetAddress UNKNOWN = InetAddress.ofLiteral("0.0.0.0");

    private Client() {
    }

    static InetAddress address(HttpRequest<?> request) {
        InetAddress peer = request.getRemoteAddress().getAddress();
        List<String> forwarded = request.getHeaders().getAll("X-Forwarded-For");
        if (!peer.isLoopbackAddress() || forwarded.isEmpty()) return peer;
        // The proxy adds the last one. The others can be invented.
        String last = forwarded.getLast();
        last = last.substring(last.lastIndexOf(',') + 1).strip();
        try {
            return InetAddress.ofLiteral(last);
        } catch (IllegalArgumentException e) {
            return UNKNOWN;
        }
    }

    static boolean isThisComputer(HttpRequest<?> request) {
        return address(request).isLoopbackAddress();
    }

    static boolean isSecure(HttpRequest<?> request) {
        return request.isSecure() || request.getRemoteAddress().getAddress().isLoopbackAddress()
                && "https".equals(request.getHeaders().get("X-Forwarded-Proto"));
    }
}
