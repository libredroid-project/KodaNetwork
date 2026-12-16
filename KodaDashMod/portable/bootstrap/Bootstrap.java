// SPDX-License-Identifier: GPL-3.0-only
package de.kodahosting.kodadash.bootstrap;

import java.io.File;
import java.net.URL;
import java.net.URLClassLoader;

/** Only this dependency-free entry point is visible to the game. Never alter its class path or Gson. */
public final class Bootstrap {
    public static void premain(String ignored) {
        start();
    }

    public static void start() {
        try {
            URL core = new File(".sys/kodadash-portable.jar").toURI().toURL();
            ClassLoader platform = ClassLoader.getSystemClassLoader().getParent();
            URLClassLoader isolated = new URLClassLoader(new URL[] { core }, platform);
            Class.forName("de.kodahosting.kodadash.core.PortableHost", true, isolated)
                    .getMethod("launch").invoke(null);
        } catch (Throwable problem) {
            System.err.println("[KodaDash] Cannot load portable dashboard: " + problem);
        }
    }
}
