// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.ui;

import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;

import java.io.IOException;
import java.io.StringReader;

/** Reflow only whitespace. Object order, duplicate keys, escapes and exact numeric tokens survive. */
final class EditorJson {
    private EditorJson() {}

    static String format(String input) throws IOException {
        try (JsonReader reader = new JsonReader(new StringReader(input))) {
            reader.setLenient(false);
            if (reader.peek() == JsonToken.END_DOCUMENT) throw new IOException();
            reader.skipValue();
            if (reader.peek() != JsonToken.END_DOCUMENT) throw new IOException();
        }
        StringBuilder out = new StringBuilder(input.length());
        boolean quoted = false;
        int depth = 0;
        char previous = 0;
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            if (out.length() > EditorDocument.LIMIT) throw new EditorDocument.TooLarge();
            if (quoted) {
                out.append(c);
                if (c == '\\') out.append(input.charAt(++i));
                else if (c == '"') quoted = false;
                continue;
            }
            if (Character.isWhitespace(c)) continue;
            boolean close = c == ']' || c == '}';
            boolean opened = previous == '[' || previous == '{';
            if (close) depth--;
            if ((close && !opened) || (!close && opened) || previous == ',') {
                out.append('\n');
                for (int level = 0; level < depth; level++) out.append("  ");
            }
            if ((c == '[' || c == '{') && ++depth > 100) throw new EditorDocument.TooLarge();
            if (c == '"') quoted = true;
            out.append(c);
            if (c == ':') out.append(' ');
            previous = c;
        }
        if (input.endsWith("\n")) out.append('\n');
        return out.toString();
    }
}
