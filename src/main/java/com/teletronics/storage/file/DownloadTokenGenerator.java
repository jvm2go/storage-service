package com.teletronics.storage.file;

import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.util.Base64;

/** 256-bit random tokens, so download links cannot be guessed. */
@Component
public class DownloadTokenGenerator {

    private final SecureRandom random = new SecureRandom();

    public String next() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
