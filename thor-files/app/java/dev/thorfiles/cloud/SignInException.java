package dev.thorfiles.cloud;

import dev.thorfiles.fs.SourceException;

/** An account has to sign in again before its call can work. */
final class SignInException extends SourceException {
    final Account account;

    SignInException(Account account, SourceException why) {
        super(Kind.SIGN_IN, why.getMessage(), why);
        this.account = account;
    }
}
