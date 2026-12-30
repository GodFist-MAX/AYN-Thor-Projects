package dev.crossbeat.core;

/**
 * Where {@link YouTube} gets an access token for {@link GoogleAccount#SCOPE}. {@link GoogleAccount} is the one the
 * apps use.
 */
public interface TokenSource {
    /** The signed-in account's name to show, or null when nobody is signed in. */
    String account();

    /**
     * A token that should work now. May block.
     *
     * @throws MusicException {@link MusicException#SIGNED_OUT} when the user has to sign in (again)
     */
    String token() throws MusicException;

    /** YouTube refused this token, so the next {@link #token()} must bring another one. */
    void drop(String token);

    /** Withdraws the app's access at Google where that's possible, and forgets the account. May block. */
    void signOut() throws MusicException;
}
