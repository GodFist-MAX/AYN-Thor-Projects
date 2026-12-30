package dev.crossbeat.core;

/**
 * Where {@link YouTube} gets an access token for {@link GoogleAccount#SCOPE}. {@link GoogleAccount} is the one the
 * apps use.
 */
public interface TokenSource {
    /** The signed-in account's name to show, or null when nobody is signed in. */
    String account();

    /** Whether Google wants the user to sign in again, as far as the last {@link #token()} showed. */
    default boolean needsSignIn() {
        return false;
    }

    /**
     * A token that should work now. May block.
     *
     * @throws MusicException {@link MusicException#SIGNED_OUT} when the user has to sign in (again)
     */
    String token() throws MusicException;

    /** YouTube refused this token, so the next {@link #token()} must bring another one. */
    void drop(String token);

    /**
     * Forgets the account, and withdraws the app's access at Google. May block.
     *
     * @throws MusicException when Google couldn't be told. The account is forgotten here all the same.
     */
    void signOut() throws MusicException;
}
