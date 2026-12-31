package vacademy.io.auth_service.core.util;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.web.util.matcher.IpAddressMatcher;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.regex.Pattern;

/**
 * The visitor's address, for limits that count per network.
 *
 * <p>Any client can send a {@code CF-Connecting-IP} header. Our API host is not proxied by
 * Cloudflare, so trusting that header from anyone would let a script name a new address on every
 * request and walk past every per-IP limit. The header is believed only when the connection itself
 * came from a Cloudflare edge address.
 *
 * <p>The connection's address is the one the ingress saw: {@code X-Real-IP}, which ingress-nginx
 * always overwrites with the peer, else the last {@code X-Forwarded-For} hop (the one our own proxy
 * added; the first hop is whatever the client wrote), else the socket.
 */
public final class TrustedClientIp {

    /** Cloudflare's published edge ranges (cloudflare.com/ips-v4 and /ips-v6). */
    private static final List<IpAddressMatcher> CLOUDFLARE = List.of(
            "173.245.48.0/20", "103.21.244.0/22", "103.22.200.0/22", "103.31.4.0/22",
            "141.101.64.0/18", "108.162.192.0/18", "190.93.240.0/20", "188.114.96.0/20",
            "197.234.240.0/22", "198.41.128.0/17", "162.158.0.0/15", "104.16.0.0/13",
            "104.24.0.0/14", "172.64.0.0/13", "131.0.72.0/22",
            "2400:cb00::/32", "2606:4700::/32", "2803:f800::/32", "2405:b500::/32",
            "2405:8100::/32", "2a06:98c0::/29", "2c0f:f248::/32"
    ).stream().map(IpAddressMatcher::new).toList();

    private static final Pattern IPV4 = Pattern.compile("^\\d{1,3}(\\.\\d{1,3}){3}$");
    private static final Pattern IPV6_CHARS = Pattern.compile("^[0-9A-Fa-f:.]+$");
    private static final int MAX_LENGTH = 64;

    private TrustedClientIp() {
    }

    public static String of(HttpServletRequest request) {
        String peer = peer(request);
        if (peer != null && isCloudflare(peer)) {
            String visitor = clean(request.getHeader("CF-Connecting-IP"));
            if (visitor != null) {
                return visitor;
            }
        }
        return peer;
    }

    /** The address that opened the connection to our ingress. */
    static String peer(HttpServletRequest request) {
        String real = clean(request.getHeader("X-Real-IP"));
        if (real != null) {
            return real;
        }
        String forwarded = request.getHeader("X-Forwarded-For");
        if (StringUtils.hasText(forwarded)) {
            String[] hops = forwarded.split(",");
            String last = clean(hops[hops.length - 1]);
            if (last != null) {
                return last;
            }
        }
        return clean(request.getRemoteAddr());
    }

    static boolean isCloudflare(String ip) {
        // Only address literals: a name would make the matcher look it up in DNS.
        if (!IPV4.matcher(ip).matches() && !(ip.indexOf(':') >= 0 && IPV6_CHARS.matcher(ip).matches())) {
            return false;
        }
        try {
            for (IpAddressMatcher range : CLOUDFLARE) {
                if (range.matches(ip)) {
                    return true;
                }
            }
        } catch (IllegalArgumentException notAnAddress) {
            return false;
        }
        return false;
    }

    private static String clean(String ip) {
        if (ip == null) {
            return null;
        }
        String s = ip.trim();
        if (s.isEmpty()) {
            return null;
        }
        return s.length() <= MAX_LENGTH ? s : s.substring(0, MAX_LENGTH);
    }
}
