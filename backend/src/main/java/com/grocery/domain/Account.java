package com.grocery.domain;

/** A signed-in customer: the permanent ID Cognito gave their account, and their email address. */
public record Account(String id, String email) {
}
