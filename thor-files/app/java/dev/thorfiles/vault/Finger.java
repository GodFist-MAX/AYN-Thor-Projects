package dev.thorfiles.vault;

import android.app.Activity;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricManager.Authenticators;
import android.hardware.biometrics.BiometricPrompt;
import android.os.CancellationSignal;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyPermanentlyInvalidatedException;
import android.security.keystore.KeyProperties;

import dev.thorfiles.app.Deck;
import dev.thorfiles.ui.Work;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.ProviderException;
import java.util.Arrays;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Seals a secret so that only a fingerprint opens it again. The key for that never leaves Android's Keystore. It works
 * once after each fingerprint, and never again after somebody has added a fingerprint to the device.
 */
final class Finger {
    /** Why there is no answer. */
    enum End {
        /** The user gave up. */
        CANCELLED,
        /** The user wants to type the password instead. */
        PASSWORD,
        /** The fingerprints of this device are others now, so the sealed secret is lost. */
        CHANGED,
        /** Too many wrong fingers, a broken reader and the like. */
        FAILED
    }

    interface Ended {
        /** Why is one sentence for the user with FAILED, and null otherwise. */
        void end(End how, String why);
    }

    private interface Use {
        byte[] of(Cipher c) throws GeneralSecurityException;
    }

    private static final String STORE = "AndroidKeyStore", ALIAS = "dev.thorfiles.finger.";
    private static final int TAG_BITS = 128;

    private Finger() {
    }

    /** Whether there is a reader, and a finger that it knows. */
    static boolean ready() {
        return can() == BiometricManager.BIOMETRIC_SUCCESS;
    }

    /** There is a reader, but no finger was set up in Android's settings. */
    static boolean empty() {
        return can() == BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED;
    }

    private static int can() {
        return Deck.context().getSystemService(BiometricManager.class).canAuthenticate(Authenticators.BIOMETRIC_STRONG);
    }

    /** Asks for the finger, seals a copy of the secret, and hands it over. The name says for what it is. */
    static void seal(String name, byte[] secret, String title, Consumer<byte[]> sealed, Ended ended) {
        ask(title, "Cancel", () -> {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, make(name));
            return c;
        }, c -> {
            c.updateAAD(known(name));
            byte[] text = c.doFinal(secret), nonce = c.getIV();
            return ByteBuffer.allocate(1 + nonce.length + text.length).put((byte) nonce.length).put(nonce).put(text).array();
        }, sealed, ended);
    }

    /** Asks for the finger and hands over the secret. Whoever gets it overwrites it after use. */
    static void open(String name, byte[] sealed, String title, Consumer<byte[]> opened, Ended ended) {
        int text = 1 + sealed[0];
        ask(title, "Use the password", () -> {
            SecretKey key = (SecretKey) store().getKey(ALIAS + name, null);
            if (key == null) throw new KeyPermanentlyInvalidatedException();
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, Arrays.copyOfRange(sealed, 1, text)));
            return c;
        }, c -> {
            c.updateAAD(known(name));
            return c.doFinal(sealed, text, sealed.length - text);
        }, opened, ended);
    }

    /** Nothing that was sealed under this name can be opened after that. */
    static void forget(String name) {
        try {
            store().deleteEntry(ALIAS + name);
        } catch (GeneralSecurityException | IOException | ProviderException e) {
            // Without what it sealed, the key is of no use to anybody.
        }
    }

    private static byte[] known(String name) {
        return name.getBytes(StandardCharsets.UTF_8);
    }

    private static KeyStore store() throws GeneralSecurityException, IOException {
        KeyStore s = KeyStore.getInstance(STORE);
        s.load(null);
        return s;
    }

    private static SecretKey make(String name) throws GeneralSecurityException {
        KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE);
        g.init(new KeyGenParameterSpec.Builder(ALIAS + name, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256)
                .setUserAuthenticationRequired(true).setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
                .setInvalidatedByBiometricEnrollment(true).build());
        return g.generateKey();
    }

    private interface Start {
        Cipher cipher() throws GeneralSecurityException, IOException;
    }

    private static void ask(String title, String otherwise, Start start, Use use, Consumer<byte[]> done, Ended ended) {
        Work.run(stop -> start.cipher(), c -> prompt(title, otherwise, c, use, done, ended), e -> {
            if (e instanceof KeyPermanentlyInvalidatedException) ended.end(End.CHANGED, null);
            else ended.end(End.FAILED, "Android's store for keys doesn't work right now.");
        });
    }

    private static void prompt(String title, String otherwise, Cipher cipher, Use use, Consumer<byte[]> done, Ended ended) {
        Activity a = Deck.activity();
        if (a == null) {
            ended.end(End.CANCELLED, null);
            return;
        }
        Executor main = a.getMainExecutor();
        new BiometricPrompt.Builder(a).setTitle(title).setAllowedAuthenticators(Authenticators.BIOMETRIC_STRONG).setConfirmationRequired(false)
                .setNegativeButton(otherwise, main, (d, i) -> ended.end(End.PASSWORD, null)).build()
                .authenticate(new BiometricPrompt.CryptoObject(cipher), new CancellationSignal(), main, new BiometricPrompt.AuthenticationCallback() {
                    @Override
                    public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult r) {
                        byte[] out;
                        try {
                            out = use.of(r.getCryptoObject().getCipher());
                        } catch (GeneralSecurityException | ProviderException e) {
                            ended.end(End.FAILED, "Android's store for keys doesn't work right now.");
                            return;
                        }
                        done.accept(out);
                    }

                    @Override
                    public void onAuthenticationError(int code, CharSequence why) {
                        boolean left = code == BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED || code == BiometricPrompt.BIOMETRIC_ERROR_CANCELED;
                        ended.end(left ? End.CANCELLED : End.FAILED, left ? null : String.valueOf(why));
                    }
                });
    }
}
