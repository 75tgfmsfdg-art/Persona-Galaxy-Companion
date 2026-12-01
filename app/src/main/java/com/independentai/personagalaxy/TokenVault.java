package com.independentai.personagalaxy;

import android.content.Context;
import android.content.SharedPreferences;
import android.hardware.fingerprint.FingerprintManager;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyPermanentlyInvalidatedException;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.KeyStoreException;
import java.security.NoSuchAlgorithmException;
import java.security.UnrecoverableKeyException;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;

/** Stores the paired-device bearer token encrypted under a fingerprint-gated Keystore key. */
final class TokenVault {
    interface Callback {
        void onSuccess(String token);
        void onFailure(String message);
    }

    private static final String PREFS = "persona_pairing_vault";
    private static final String KEY_ALIAS = "persona_device_token_aes_gcm";
    private static final String IV_KEY = "iv";
    private static final String DATA_KEY = "ciphertext";

    private final Context context;
    private final SharedPreferences preferences;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    TokenVault(Context context) {
        this.context = context.getApplicationContext();
        this.preferences = this.context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    boolean hasToken() {
        return preferences.contains(IV_KEY) && preferences.contains(DATA_KEY);
    }

    boolean canUseFingerprint() {
        FingerprintManager manager = context.getSystemService(FingerprintManager.class);
        return manager != null && manager.isHardwareDetected() && manager.hasEnrolledFingerprints();
    }

    void encryptAndStore(String token, Callback callback) {
        if (!canUseFingerprint()) {
            callback.onFailure("This app needs an enrolled fingerprint to protect its saved pairing. Set one up in Android Settings, then pair again.");
            return;
        }
        try {
            ensureKey();
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, getKey());
            authenticate(cipher, new CryptoCallback() {
                @Override public void onAuthenticated(Cipher authenticatedCipher) {
                    try {
                        byte[] encrypted = authenticatedCipher.doFinal(token.getBytes(StandardCharsets.UTF_8));
                        byte[] iv = authenticatedCipher.getIV();
                        if (iv == null || encrypted == null || encrypted.length == 0) {
                            callback.onFailure("The secure token could not be saved.");
                            return;
                        }
                        boolean saved = preferences.edit()
                                .putString(IV_KEY, Base64.encodeToString(iv, Base64.NO_WRAP))
                                .putString(DATA_KEY, Base64.encodeToString(encrypted, Base64.NO_WRAP))
                                .commit();
                        if (!saved) callback.onFailure("The encrypted pairing could not be written to this phone.");
                        else callback.onSuccess(token);
                    } catch (Exception ex) {
                        callback.onFailure("The fingerprint-secured pairing could not be saved. Pair again and retry.");
                    }
                }

                @Override public void onFailure(String message) { callback.onFailure(message); }
            });
        } catch (Exception ex) {
            callback.onFailure("Android Keystore could not prepare secure pairing. Check the phone's screen lock and fingerprint setup.");
        }
    }

    void unlock(Callback callback) {
        if (!hasToken()) {
            callback.onFailure("No saved Persona pairing was found. Pair this phone again from your Persona server.");
            return;
        }
        if (!canUseFingerprint()) {
            forget();
            callback.onFailure("The saved pairing is no longer protected by an available fingerprint. Pair this phone again after setting up a fingerprint.");
            return;
        }
        try {
            KeyStore store = KeyStore.getInstance("AndroidKeyStore");
            store.load(null);
            SecretKey key = (SecretKey) store.getKey(KEY_ALIAS, null);
            if (key == null) throw new KeyStoreException("Missing secure key");

            byte[] iv = Base64.decode(preferences.getString(IV_KEY, ""), Base64.NO_WRAP);
            byte[] ciphertext = Base64.decode(preferences.getString(DATA_KEY, ""), Base64.NO_WRAP);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new javax.crypto.spec.GCMParameterSpec(128, iv));
            authenticate(cipher, new CryptoCallback() {
                @Override public void onAuthenticated(Cipher authenticatedCipher) {
                    try {
                        String token = new String(authenticatedCipher.doFinal(ciphertext), StandardCharsets.UTF_8);
                        if (token.trim().isEmpty()) callback.onFailure("The saved pairing is empty. Pair this phone again.");
                        else callback.onSuccess(token);
                    } catch (Exception ex) {
                        forget();
                        callback.onFailure("The saved pairing could not be opened. Pair this phone again from your Persona server.");
                    }
                }

                @Override public void onFailure(String message) { callback.onFailure(message); }
            });
        } catch (KeyPermanentlyInvalidatedException ex) {
            forget();
            callback.onFailure("Fingerprint enrollment changed, so Android invalidated the saved key. Pair this phone again.");
        } catch (UnrecoverableKeyException | NoSuchAlgorithmException ex) {
            forget();
            callback.onFailure("Android could not recover the saved secure key. Pair this phone again.");
        } catch (Exception ex) {
            forget();
            callback.onFailure("The secure pairing is unavailable. Pair this phone again from your Persona server.");
        }
    }

    void forget() {
        preferences.edit().clear().commit();
        try {
            KeyStore store = KeyStore.getInstance("AndroidKeyStore");
            store.load(null);
            if (store.containsAlias(KEY_ALIAS)) store.deleteEntry(KEY_ALIAS);
        } catch (Exception ignored) {
            // Clearing local ciphertext still prevents this app from reusing the saved token.
        }
    }

    private SecretKey getKey() throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        return (SecretKey) store.getKey(KEY_ALIAS, null);
    }

    private void ensureKey() throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (store.containsAlias(KEY_ALIAS)) return;
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        KeyGenParameterSpec spec = new KeyGenParameterSpec.Builder(KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .setUserAuthenticationRequired(true)
                .setUserAuthenticationValidityDurationSeconds(-1)
                .setInvalidatedByBiometricEnrollment(true)
                .build();
        generator.init(spec);
        generator.generateKey();
    }

    private interface CryptoCallback {
        void onAuthenticated(Cipher cipher);
        void onFailure(String message);
    }

    private void authenticate(Cipher cipher, CryptoCallback callback) {
        FingerprintManager manager = context.getSystemService(FingerprintManager.class);
        if (manager == null || !manager.isHardwareDetected() || !manager.hasEnrolledFingerprints()) {
            callback.onFailure("Fingerprint hardware or enrollment is unavailable.");
            return;
        }
        CancellationSignal cancellation = new CancellationSignal();
        try {
            manager.authenticate(new FingerprintManager.CryptoObject(cipher), cancellation, 0,
                    new FingerprintManager.AuthenticationCallback() {
                        @Override public void onAuthenticationSucceeded(FingerprintManager.AuthenticationResult result) {
                            FingerprintManager.CryptoObject object = result.getCryptoObject();
                            Cipher authenticated = object == null ? null : object.getCipher();
                            if (authenticated == null) callback.onFailure("Fingerprint verification did not unlock the secure key.");
                            else callback.onAuthenticated(authenticated);
                        }

                        @Override public void onAuthenticationError(int errorCode, CharSequence errString) {
                            callback.onFailure("Fingerprint verification stopped: " + errString);
                        }

                        @Override public void onAuthenticationFailed() {
                            // Keep the system prompt open so the owner can try again.
                        }
                    }, mainHandler);
        } catch (SecurityException | IllegalArgumentException ex) {
            callback.onFailure("Android could not start fingerprint verification.");
        }
    }
}

