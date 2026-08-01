/*
 * Decompiled with CFR 0.152.
 */
package com.dino.bridge;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;

final class BoundedUtf8LineReader {
    private static final Charset UTF_8 = Charset.forName("UTF-8");
    private final InputStream input;
    private final int maximumBytes;
    private final byte[] incoming = new byte[8192];
    private final ByteArrayOutputStream line = new ByteArrayOutputStream(1024);
    private int incomingIndex;
    private int incomingLength;

    BoundedUtf8LineReader(InputStream input, int maximumBytes) {
        if (input == null || maximumBytes <= 0) {
            throw new IllegalArgumentException("input and a positive byte bound are required");
        }
        this.input = input;
        this.maximumBytes = maximumBytes;
    }

    String readLine() throws IOException {
        block0: while (true) {
            if (this.incomingIndex >= this.incomingLength) {
                this.incomingLength = this.input.read(this.incoming);
                this.incomingIndex = 0;
                if (this.incomingLength < 0) {
                    if (this.line.size() == 0) {
                        return null;
                    }
                    throw new IOException("planner closed with an unterminated message");
                }
            }
            while (true) {
                int value;
                if (this.incomingIndex >= this.incomingLength) continue block0;
                if ((value = this.incoming[this.incomingIndex++] & 0xFF) == 10) {
                    byte[] encoded = this.line.toByteArray();
                    this.line.reset();
                    int length = encoded.length;
                    if (length > 0 && encoded[length - 1] == 13) {
                        --length;
                    }
                    return BoundedUtf8LineReader.decode(encoded, length);
                }
                if (this.line.size() >= this.maximumBytes) {
                    throw new IOException("planner message exceeds " + this.maximumBytes + " bytes");
                }
                this.line.write(value);
            }
        }
    }

    private static String decode(byte[] encoded, int length) throws IOException {
        CharsetDecoder decoder = UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT);
        try {
            CharBuffer decoded = decoder.decode(ByteBuffer.wrap(encoded, 0, length));
            return decoded.toString();
        }
        catch (CharacterCodingException error) {
            throw new IOException("planner message is not valid UTF-8", error);
        }
    }
}

