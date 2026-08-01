/*
 * Decompiled with CFR 0.152.
 */
package com.dino;

final class SafeChat {
    private SafeChat() {
    }

    static String sanitize(String text) {
        if (text == null) {
            return "";
        }
        StringBuilder safe = new StringBuilder(Math.min(256, text.length()));
        for (int index = 0; index < text.length() && safe.length() < 256; ++index) {
            char value = text.charAt(index);
            if (value == '\u00a7') {
                if (index + 1 >= text.length()) continue;
                ++index;
                continue;
            }
            if (Character.isISOControl(value)) {
                safe.append(' ');
                continue;
            }
            safe.append(value);
        }
        return safe.toString();
    }
}

