package com.loyaltypoints.api.http;

import java.io.IOException;

/** Thrown while reading a request body that exceeds the configured limit. */
public class BodyTooLargeException extends IOException {

    public BodyTooLargeException(int limitBytes) {
        super("Request body exceeds " + limitBytes + " bytes");
    }
}
