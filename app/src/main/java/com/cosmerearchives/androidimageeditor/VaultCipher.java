package com.cosmerearchives.androidimageeditor;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Each record is a fresh 96-bit nonce followed by ciphertext and a 128-bit tag. */
final class VaultCipher {
    static byte[] seal(SecretKey key, String name, byte[] data) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key);
        cipher.updateAAD(name.getBytes(StandardCharsets.UTF_8));
        byte[] iv = cipher.getIV();
        if (iv.length != 12) throw new GeneralSecurityException("Unexpected nonce length");
        byte[] record = Arrays.copyOf(iv, 12 + cipher.getOutputSize(data.length));
        cipher.doFinal(data, 0, data.length, record, 12);
        return record;
    }

    static byte[] open(SecretKey key, String name, byte[] record) throws GeneralSecurityException {
        if (record.length < 28) throw new GeneralSecurityException("Incomplete record");
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, record, 0, 12));
        cipher.updateAAD(name.getBytes(StandardCharsets.UTF_8));
        return cipher.doFinal(record, 12, record.length - 12);
    }
}
