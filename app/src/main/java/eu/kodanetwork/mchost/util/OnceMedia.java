// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.util;

import java.security.*;
import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;
import javax.crypto.spec.GCMParameterSpec;
import java.util.Base64;

public final class OnceMedia {
    public final String secret;
    public final byte[] payload;

    public OnceMedia(byte[] source) throws GeneralSecurityException {
        SecureRandom random = new SecureRandom();
        byte[] key = new byte[32], iv = new byte[12];
        random.nextBytes(key);
        random.nextBytes(iv);
        secret = Base64.getEncoder().encodeToString(key);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE,new SecretKeySpec(key,"AES"),new GCMParameterSpec(128,iv));
        payload = new byte[iv.length + cipher.getOutputSize(source.length)];
        System.arraycopy(iv,0,payload,0,iv.length);
        cipher.doFinal(source,0,source.length,payload,iv.length);
    }
}
