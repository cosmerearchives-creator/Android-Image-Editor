package com.cosmerearchives.androidimageeditor;

import java.nio.ByteBuffer;
import java.security.*;
import java.util.Arrays;
import javax.crypto.*;
import javax.crypto.spec.*;

final class GalleryKey {
    private static final int VERSION = 0x47504b01;
    static final int PIN_VERSION = 0x47504b02;

    static boolean isPin(char[] value) {
        if (value.length!=4) return false;
        for (char c:value) if (c<'0' || c>'9') return false;
        return true;
    }

    private static final String PURPOSE = "gallery-key-v1";

    private static SecretKey derive(char[] password, byte[] salt) throws GeneralSecurityException {
        PBEKeySpec spec = new PBEKeySpec(password, salt, 600_000, 256);
        try {
            byte[] raw = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                    .generateSecret(spec).getEncoded();
            try { return new SecretKeySpec(raw, "AES"); }
            finally { Arrays.fill(raw, (byte)0); }
        } finally { spec.clearPassword(); }
    }

    static byte[] wrap(char[] password, byte[] key) throws GeneralSecurityException {
        // Explicitly unlocked galleries retain a separate media key alongside their files.
        if (password.length == 0) return ByteBuffer.allocate(36).putInt(0x4f50454e).put(key).array();
        byte[] salt = new byte[16];
        new SecureRandom().nextBytes(salt);
        byte[] sealed = VaultCipher.seal(derive(password, salt), PURPOSE, key);
        return ByteBuffer.allocate(20 + sealed.length).putInt(isPin(password) ? PIN_VERSION : VERSION).put(salt).put(sealed).array();
    }

    static byte[] unwrap(char[] password, byte[] record) throws GeneralSecurityException {
        if (record.length == 36 && password.length == 0 && ByteBuffer.wrap(record).getInt() == 0x4f50454e)
            return Arrays.copyOfRange(record,4,36);
        int version=record.length==80 ? ByteBuffer.wrap(record).getInt() : 0;
        if (version != VERSION && (version != PIN_VERSION || !isPin(password)))
            throw new GeneralSecurityException("Unknown key format");
        return VaultCipher.open(derive(password, Arrays.copyOfRange(record,4,20)),
                PURPOSE, Arrays.copyOfRange(record,20,80));
    }
}
