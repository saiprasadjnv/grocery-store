package com.grocery.http;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.grocery.domain.Account;

class TokenReaderTest {
    private static final String ADMIN_POOL = "https://cognito-idp.us-east-2.amazonaws.com/us-east-2_ADMINS";
    private static final String CUSTOMER_POOL = "https://cognito-idp.us-east-2.amazonaws.com/us-east-2_CUSTOMERS";

    private final TokenReader tokens = new TokenReader("us-east-2", "us-east-2_ADMINS", "us-east-2_CUSTOMERS");

    private static Map<String, String> claims(String issuer, String use) {
        Map<String, String> claims = new HashMap<>();
        claims.put("sub", "id-1");
        claims.put("iss", issuer);
        claims.put("token_use", use);
        claims.put("email", "someone@example.com");
        return claims;
    }

    @Test
    void aTokenFromTheAdminPoolMakesAnAdmin() {
        assertEquals(Caller.admin("someone@example.com"), tokens.read(claims(ADMIN_POOL, "id")));
    }

    @Test
    void aTokenFromTheCustomerPoolMakesACustomerAndNeverAnAdmin() {
        Caller caller = tokens.read(claims(CUSTOMER_POOL, "id"));
        assertEquals(new Account("id-1", "someone@example.com"), caller.customer());
        assertNull(caller.admin());
    }

    @Test
    void anythingElseIsAnonymous() {
        assertEquals(Caller.ANONYMOUS, tokens.read(null));
        assertEquals(Caller.ANONYMOUS, tokens.read(Map.of()));
        assertEquals(Caller.ANONYMOUS, tokens.read(claims("https://cognito-idp.us-east-2.amazonaws.com/us-east-2_OTHER", "id")));
        assertEquals(Caller.ANONYMOUS, tokens.read(claims(ADMIN_POOL + "x", "id")));
        assertEquals(Caller.ANONYMOUS, tokens.read(claims(ADMIN_POOL, "access")));
        Map<String, String> noSubject = claims(ADMIN_POOL, "id");
        noSubject.remove("sub");
        assertEquals(Caller.ANONYMOUS, tokens.read(noSubject));
    }

    @Test
    void aFunctionWithoutPoolSettingsTrustsNobody() {
        TokenReader unconfigured = new TokenReader("us-east-2", null, "");
        assertEquals(Caller.ANONYMOUS, unconfigured.read(claims(ADMIN_POOL, "id")));
        assertEquals(Caller.ANONYMOUS, unconfigured.read(claims("https://cognito-idp.us-east-2.amazonaws.com/null", "id")));
        assertEquals(Caller.ANONYMOUS, unconfigured.read(claims("https://cognito-idp.us-east-2.amazonaws.com/", "id")));
    }
}
