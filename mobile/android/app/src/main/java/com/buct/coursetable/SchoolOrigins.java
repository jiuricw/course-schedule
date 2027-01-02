package com.buct.coursetable;

import java.net.URI;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;

/** Exact DNS hosts, only standard HTTPS. Do not use suffix/substring matching on a URL. */
final class SchoolOrigins {
    private final Set<String> trusted = new CopyOnWriteArraySet<>();

    static String host(String url) {
        if (url == null || url.length() > 8192 || url.indexOf('\\') != -1) return null;
        try {
            URI u = new URI(url);
            String host = u.getHost();
            if (!"https".equalsIgnoreCase(u.getScheme()) || u.isOpaque() || u.getRawUserInfo() != null
                    || host == null || host.length() > 253 || host.endsWith(".")
                    || !host.matches("(?i)[a-z0-9.-]+\\.[a-z]{2,63}")) return null;
            if (!u.getRawAuthority().equalsIgnoreCase(host) &&
                    !u.getRawAuthority().equalsIgnoreCase(host + ":443")) return null;
            host = host.toLowerCase(Locale.ROOT);
            if (host.startsWith("xn--") || host.contains(".xn--")) return null;
            return host;
        } catch (Exception badAddress) { return null; }
    }

    void reset() { trusted.clear(); }
    void confirm(String url) {
        String host = host(url);
        if (host == null) throw new IllegalArgumentException();
        trusted.add(host);
    }
    boolean allows(String url) {
        String name = host(url);
        return name != null && trusted.contains(name);
    }
}
