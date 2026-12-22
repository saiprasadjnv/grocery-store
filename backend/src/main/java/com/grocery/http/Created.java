package com.grocery.http;

/** Wrap a route's result in this to answer 201 Created instead of 200 OK. */
public record Created(Object body) {
}
