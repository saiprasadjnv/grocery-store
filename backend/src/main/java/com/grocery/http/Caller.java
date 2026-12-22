package com.grocery.http;

import com.grocery.domain.Account;

/**
 * Who is making a call, as proven by the sign-in token API Gateway verified: an admin (their
 * email), a customer (their account), or nobody.
 */
public record Caller(String admin, Account customer) {
    public static final Caller ANONYMOUS = new Caller(null, null);

    public static Caller admin(String email) {
        return new Caller(email, null);
    }

    public static Caller customer(Account account) {
        return new Caller(null, account);
    }
}
