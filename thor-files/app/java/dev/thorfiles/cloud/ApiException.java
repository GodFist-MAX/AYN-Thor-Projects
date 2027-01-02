package dev.thorfiles.cloud;

import dev.thorfiles.fs.SourceException;

/** A service has said no. */
final class ApiException extends SourceException {
    /** The service's own word for it, such as "itemNotFound", and its whole answer. */
    final String code;
    final Json answer;
    /** The service is only busy. */
    boolean busy;
    /** So many milliseconds it asks to be left alone. */
    long wait;
    /** The access token isn't good any more. A new one may solve that. */
    boolean token;

    ApiException(Kind kind, String message, String code, Json answer) {
        super(kind, message);
        this.code = code;
        this.answer = answer;
    }

    ApiException busy() {
        busy = true;
        return this;
    }

    ApiException token() {
        token = true;
        return this;
    }
}
