package com.ispmanager.app.data;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/** FreeBSD "$1$" password hash, the format Ubiquiti airOS keeps in system.cfg. */
public final class Md5Crypt {
    private static final String ITOA64 = "./0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz";

    private Md5Crypt() {}

    public static String hash(String password, String salt) {
        try {
            byte[] pw = password.getBytes(StandardCharsets.UTF_8);
            byte[] sl = salt.getBytes(StandardCharsets.UTF_8);
            byte[] magic = "$1$".getBytes(StandardCharsets.UTF_8);

            MessageDigest ctx = MessageDigest.getInstance("MD5");
            ctx.update(pw);
            ctx.update(magic);
            ctx.update(sl);

            MessageDigest alt = MessageDigest.getInstance("MD5");
            alt.update(pw);
            alt.update(sl);
            alt.update(pw);
            byte[] fin = alt.digest();

            for (int pl = pw.length; pl > 0; pl -= 16) {
                ctx.update(fin, 0, Math.min(16, pl));
            }
            for (int i = pw.length; i != 0; i >>= 1) {
                if ((i & 1) != 0) ctx.update((byte) 0);
                else ctx.update(pw[0]);
            }
            fin = ctx.digest();

            for (int i = 0; i < 1000; i++) {
                MessageDigest c = MessageDigest.getInstance("MD5");
                if ((i & 1) != 0) c.update(pw); else c.update(fin, 0, 16);
                if (i % 3 != 0) c.update(sl);
                if (i % 7 != 0) c.update(pw);
                if ((i & 1) != 0) c.update(fin, 0, 16); else c.update(pw);
                fin = c.digest();
            }

            StringBuilder sb = new StringBuilder("$1$").append(salt).append('$');
            to64(sb, ((fin[0] & 0xff) << 16) | ((fin[6] & 0xff) << 8) | (fin[12] & 0xff), 4);
            to64(sb, ((fin[1] & 0xff) << 16) | ((fin[7] & 0xff) << 8) | (fin[13] & 0xff), 4);
            to64(sb, ((fin[2] & 0xff) << 16) | ((fin[8] & 0xff) << 8) | (fin[14] & 0xff), 4);
            to64(sb, ((fin[3] & 0xff) << 16) | ((fin[9] & 0xff) << 8) | (fin[15] & 0xff), 4);
            to64(sb, ((fin[4] & 0xff) << 16) | ((fin[10] & 0xff) << 8) | (fin[5] & 0xff), 4);
            to64(sb, fin[11] & 0xff, 2);
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void to64(StringBuilder sb, int value, int n) {
        while (n-- > 0) {
            sb.append(ITOA64.charAt(value & 0x3f));
            value >>= 6;
        }
    }
}
