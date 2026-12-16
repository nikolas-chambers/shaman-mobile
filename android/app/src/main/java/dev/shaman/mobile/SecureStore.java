package dev.shaman.mobile;

import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Secrets (the server token) encrypted with an AES-GCM key that lives in the Android Keystore
 * and never leaves it. Prefs hold only "iv:ciphertext"; a copied prefs file or backup is useless.
 */
final class SecureStore {
  private static final String KEY_ALIAS = "shaman.secrets";

  private SecureStore() {}

  private static SecretKey key() throws Exception {
    KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
    ks.load(null);
    if (ks.containsAlias(KEY_ALIAS)) return ((KeyStore.SecretKeyEntry) ks.getEntry(KEY_ALIAS, null)).getSecretKey();
    KeyGenerator gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
    gen.init(new KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
        .build());
    return gen.generateKey();
  }

  static void put(SharedPreferences prefs, String name, String value) {
    try {
      Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
      c.init(Cipher.ENCRYPT_MODE, key());
      byte[] ct = c.doFinal(value.getBytes(StandardCharsets.UTF_8));
      String packed = Base64.encodeToString(c.getIV(), Base64.NO_WRAP) + ":" + Base64.encodeToString(ct, Base64.NO_WRAP);
      prefs.edit().putString(name + "_enc", packed).remove(name).apply();
    } catch (Exception e) {
      prefs.edit().remove(name + "_enc").remove(name).apply();  // never fall back to plaintext
    }
  }

  /** Reads the secret; a plaintext value left by older versions is migrated on first read. */
  static String get(SharedPreferences prefs, String name) {
    String legacy = prefs.getString(name, null);
    if (legacy != null) {
      put(prefs, name, legacy);
      return legacy;
    }
    String packed = prefs.getString(name + "_enc", null);
    if (packed == null) return "";
    try {
      String[] parts = packed.split(":", 2);
      Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
      c.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)));
      return new String(c.doFinal(Base64.decode(parts[1], Base64.NO_WRAP)), StandardCharsets.UTF_8);
    } catch (Exception e) {
      return "";  // key lost (e.g. restored to a new phone): pair again
    }
  }
}
