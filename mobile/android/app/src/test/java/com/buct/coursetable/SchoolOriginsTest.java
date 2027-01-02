package com.buct.coursetable;

import org.junit.Test;
import static org.junit.Assert.*;

public class SchoolOriginsTest {
    @Test public void noImplicitTrustOnRedirect() {
        SchoolOrigins policy = new SchoolOrigins();
        String school = "https://jw.example.edu.cn/jwglxt";
        String cas = "https://cas.example.edu.cn/login";
        assertFalse(policy.allows(school));
        policy.confirm(school);
        assertTrue(policy.allows("https://JW.example.edu.cn:443/path?next=x"));
        assertFalse(policy.allows(cas));
        policy.confirm(cas);
        assertTrue(policy.allows(cas));
        for (String url : new String[]{"http://jw.example.edu.cn", "https://jw.example.edu.cn.evil.example",
                "https://evil.example/?jw.example.edu.cn", "https://user@jw.example.edu.cn",
                "https://jw.example.edu.cn@evil.example", "file:///tmp", "intent://jw.example.edu.cn",
                "https://jw.example.edu.cn.:443", "https://jw.example.edu.cn:8443", "javascript:alert(1)",
                "https://jw.example.edu.cn\\@evil.example","https://jw.example.edu.cn%2fevil.example",
                "https://evil.example\\@jw.example.edu.cn", null}) assertFalse(policy.allows(url));
        policy.reset();
        assertFalse(policy.allows(school));
        assertFalse(policy.allows(cas));
    }
    @Test public void refuseInvalidAuthorities() {
        for (String url : new String[]{"https://127.0.0.1", "https://[::1]", "https://localhost",
                "https://a..foo.edu", "https://school.edu:", "https://xn--aa.edu.cn", "https:school.edu",
                "https://a.edu:80/x", "https://school.edu/%zz"}) assertNull(url, SchoolOrigins.host(url));
    }
}
