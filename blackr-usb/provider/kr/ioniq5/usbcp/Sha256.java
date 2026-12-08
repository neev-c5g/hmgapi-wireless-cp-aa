// SPDX-License-Identifier: AGPL-3.0-or-later
package kr.ioniq5.usbcp;

import static java.lang.Integer.rotateRight;

/** FIPS 180-4 SHA-256 for the standalone verifier on head units without a JCA provider. */
final class Sha256 {
    private static final int[] ROUND_CONSTANTS = {
        0x428a2f98, 0x71374491, 0xb5c0fbcf, 0xe9b5dba5, 0x3956c25b, 0x59f111f1, 0x923f82a4, 0xab1c5ed5,
        0xd807aa98, 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, 0x80deb1fe, 0x9bdc06a7, 0xc19bf174,
        0xe49b69c1, 0xefbe4786, 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
        0x983e5152, 0xa831c66d, 0xb00327c8, 0xbf597fc7, 0xc6e00bf3, 0xd5a79147, 0x06ca6351, 0x14292967,
        0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13, 0x650a7354, 0x766a0abb, 0x81c2c92e, 0x92722c85,
        0xa2bfe8a1, 0xa81a664b, 0xc24b8b70, 0xc76c51a3, 0xd192e819, 0xd6990624, 0xf40e3585, 0x106aa070,
        0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
        0x748f82ee, 0x78a5636f, 0x84c87814, 0x8cc70208, 0x90befffa, 0xa4506ceb, 0xbef9a3f7, 0xc67178f2
    };

    private Sha256() {}

    static byte[] digest(byte[] input) {
        int[] state = {
            0x6a09e667, 0xbb67ae85, 0x3c6ef372, 0xa54ff53a,
            0x510e527f, 0x9b05688c, 0x1f83d9ab, 0x5be0cd19
        };
        int[] words = new int[64];
        int offset = 0;
        while (input.length - offset >= 64) {
            compress(input, offset, state, words);
            offset += 64;
        }

        int remaining = input.length - offset;
        byte[] tail = new byte[remaining < 56 ? 64 : 128];
        System.arraycopy(input, offset, tail, 0, remaining);
        tail[remaining] = (byte) 0x80;
        long bitLength = (long) input.length * 8;
        for (int i = 0; i < 8; i++) {
            tail[tail.length - 1 - i] = (byte) (bitLength >>> (8 * i));
        }
        for (int block = 0; block < tail.length; block += 64) {
            compress(tail, block, state, words);
        }

        byte[] result = new byte[32];
        for (int i = 0; i < state.length; i++) {
            result[i * 4] = (byte) (state[i] >>> 24);
            result[i * 4 + 1] = (byte) (state[i] >>> 16);
            result[i * 4 + 2] = (byte) (state[i] >>> 8);
            result[i * 4 + 3] = (byte) state[i];
        }
        return result;
    }

    private static void compress(byte[] block, int offset, int[] state, int[] words) {
        for (int i = 0; i < 16; i++) {
            int j = offset + i * 4;
            words[i] = ((block[j] & 255) << 24) | ((block[j + 1] & 255) << 16)
                    | ((block[j + 2] & 255) << 8) | (block[j + 3] & 255);
        }
        for (int i = 16; i < 64; i++) {
            int x = words[i - 15];
            int y = words[i - 2];
            int sigma0 = rotateRight(x, 7) ^ rotateRight(x, 18) ^ (x >>> 3);
            int sigma1 = rotateRight(y, 17) ^ rotateRight(y, 19) ^ (y >>> 10);
            words[i] = words[i - 16] + sigma0 + words[i - 7] + sigma1;
        }

        int a = state[0], b = state[1], c = state[2], d = state[3];
        int e = state[4], f = state[5], g = state[6], h = state[7];
        for (int i = 0; i < 64; i++) {
            int sum1 = rotateRight(e, 6) ^ rotateRight(e, 11) ^ rotateRight(e, 25);
            int choice = (e & f) ^ (~e & g);
            int t1 = h + sum1 + choice + ROUND_CONSTANTS[i] + words[i];
            int sum0 = rotateRight(a, 2) ^ rotateRight(a, 13) ^ rotateRight(a, 22);
            int majority = (a & b) ^ (a & c) ^ (b & c);
            int t2 = sum0 + majority;
            h = g;
            g = f;
            f = e;
            e = d + t1;
            d = c;
            c = b;
            b = a;
            a = t1 + t2;
        }
        state[0] += a;
        state[1] += b;
        state[2] += c;
        state[3] += d;
        state[4] += e;
        state[5] += f;
        state[6] += g;
        state[7] += h;
    }
}
