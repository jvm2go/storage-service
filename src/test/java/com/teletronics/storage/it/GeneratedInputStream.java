package com.teletronics.storage.it;

import java.io.InputStream;
import java.util.SplittableRandom;

/**
 * Produces {@code length} pseudo-random bytes without keeping them in memory.
 * Same seed gives the same content, which is handy for duplicate-content tests.
 */
public class GeneratedInputStream extends InputStream {

    private final long length;
    private final SplittableRandom random;
    private long position;

    public GeneratedInputStream(long length, long seed) {
        this.length = length;
        this.random = new SplittableRandom(seed);
    }

    @Override
    public int read() {
        if (position >= length) {
            return -1;
        }
        position++;
        return random.nextInt(256);
    }

    @Override
    public int read(byte[] b, int off, int len) {
        if (position >= length) {
            return -1;
        }
        int n = (int) Math.min(len, length - position);
        for (int i = 0; i < n; i++) {
            b[off + i] = (byte) random.nextInt(256);
        }
        position += n;
        return n;
    }
}
