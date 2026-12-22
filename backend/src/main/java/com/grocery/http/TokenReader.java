package com.grocery.http;

import java.util.Map;

import com.grocery.domain.Account;

/**
 * Works out who is calling from the claims of a Cognito token. API Gateway has already checked
 * the token's signature and expiry; this decides what the token entitles its holder to.
 *
 * Admins and customers sign in to two separate user pools, and a token says which pool issued it.
 * Anyone can create a customer account, so a customer token must never count as an admin's: only
 * a token issued by the admin pool makes its holder an admin.
 */
public final class TokenReader {
    private final String adminIssuer;
    private final String customerIssuer;

    public TokenReader(String region, String adminPoolId, String customerPoolId) {
        this.adminIssuer = issuer(region, adminPoolId);
        this.customerIssuer = issuer(region, customerPoolId);
    }

    private static String issuer(String region, String poolId) {
        if (region == null || region.isBlank() || poolId == null || poolId.isBlank()) return null;
        return "https://cognito-idp." + region + ".amazonaws.com/" + poolId;
    }

    public Caller read(Map<String, String> claims) {
        if (claims == null) return Caller.ANONYMOUS;
        String id = claims.get("sub");
        String issuer = claims.get("iss");
        // Only ID tokens carry the email address; access tokens are for other uses.
        if (id == null || issuer == null || !"id".equals(claims.get("token_use"))) return Caller.ANONYMOUS;
        String email = claims.get("email");
        if (issuer.equals(adminIssuer)) return Caller.admin(email != null ? email : id);
        if (issuer.equals(customerIssuer)) return Caller.customer(new Account(id, email));
        return Caller.ANONYMOUS;
    }
}
