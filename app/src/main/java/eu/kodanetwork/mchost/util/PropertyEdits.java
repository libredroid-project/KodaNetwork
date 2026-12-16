// SPDX-License-Identifier: GPL-3.0-only
package eu.kodanetwork.mchost.util;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Patch already escaped property values. Preserve comments, encodings and unrelated logical lines. */
public final class PropertyEdits {
    private PropertyEdits() {}

    public static synchronized void write(File file,Map<String,String> values) throws IOException {
        if (values.isEmpty()) return;
        Path path=file.toPath();
        byte[] bytes=Files.exists(path)?Files.readAllBytes(path):new byte[0];
        String original=new String(bytes,StandardCharsets.ISO_8859_1);
        String newline=original.contains("\r\n")?"\r\n":"\n";
        StringBuilder text=new StringBuilder();
        try (BufferedReader reader=new BufferedReader(new StringReader(original))) {
            for (String line;(line=reader.readLine())!=null;) {
                String start=line.trim();
                StringBuilder group=new StringBuilder(line);
                if (!start.startsWith("#") && !start.startsWith("!")) {
                    while (continues(line) && (line=reader.readLine())!=null) group.append(newline).append(line);
                    int split=0;
                    while (split<start.length() && "=: \t\f".indexOf(start.charAt(split))<0) split++;
                    if (values.containsKey(start.substring(0,split))) continue;
                }
                text.append(group).append(newline);
            }
        }
        for (var entry:values.entrySet()) {
            String value=entry.getValue();
            if (value==null || value.contains("\n") || value.contains("\r"))
                throw new IOException("Unescaped property");
            text.append(entry.getKey()).append('=');
            for (int i=0;i<value.length();i++) {
                char c=value.charAt(i);
                if (c>0x7e) text.append(String.format(Locale.ROOT,"\\u%04X",(int)c));
                else text.append(c);
            }
            text.append(newline);
        }
        if (original.contentEquals(text)) return;
        Path tmp=Files.createTempFile(path.toAbsolutePath().getParent(),".server-", ".tmp");
        try {
            Files.write(tmp,text.toString().getBytes(StandardCharsets.ISO_8859_1));
            if (Files.exists(path) && !Arrays.equals(bytes,Files.readAllBytes(path)))
                throw new IOException("Properties changed while saving");
            Files.move(tmp,path,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        } finally { Files.deleteIfExists(tmp); }
    }

    private static boolean continues(String line) {
        int i=line.length();
        while(i>0 && line.charAt(i-1)=='\\') i--;
        return (line.length()-i)%2!=0;
    }
}
