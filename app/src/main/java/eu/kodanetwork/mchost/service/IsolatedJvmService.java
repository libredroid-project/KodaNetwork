/*
 * Copyright (c) 2026 KodaHosting
 *
 * This file is part of KodaHosting (KodaNetwork).
 * KodaHosting is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
 * Foundation, version 3 of the License.
 *
 * KodaHosting is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY, without even the implied warranty of MERCHANTABILITY or FITNESS FOR A
 * PARTICULAR PURPOSE. See the GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License along with
 * KodaHosting. If not, see <https://www.gnu.org/licenses/>.
 *
 * SPDX-FileCopyrightText: 2026 KodaHosting
 * SPDX-License-Identifier: GPL-3.0-only
 */
package eu.kodanetwork.mchost.service;

import android.app.Service;
import android.content.Intent;
import android.os.IBinder;
import android.os.Process;
import android.os.RemoteException;
import android.util.Log;

import eu.kodanetwork.mchost.IJvmService;

public class IsolatedJvmService extends Service {

    private static final String TAG = "IsolatedJvmService";

    private static Throwable initError = null;

    static {
        try {
            System.loadLibrary("c++_shared");
        } catch (Throwable t) {
            Log.e(TAG, "Failed to load c++_shared", t);
        }
        try {
            System.loadLibrary("embeddedjvm");
        } catch (Throwable t) {
            initError = t;
            Log.e(TAG, "Failed to load embeddedjvm", t);
        }
    }

    public static native int startEmbeddedJvmNative(String libJvmPath, String jarPath, int ramMb, String mainClass, String workDir);

    private final IJvmService.Stub binder = new IJvmService.Stub() {
        @Override
        public int startJvm(String libJvmPath, String jarPath, int ramMb, String mainClass, String workDir, boolean ultra) throws RemoteException {
            Log.i(TAG, "Starting JVM in isolated process (PID " + Process.myPid() + ") ultra=" + ultra);
            
            if (initError != null) {
                Log.e(TAG, "Cannot start JVM because koda_mchost failed to load", initError);
                return -99;
            }

            try {
                // stdin has to come from in.fifo, that is the pipe in the work dir
                try {
                    java.io.File inFifo = new java.io.File(workDir, "in.fifo");
                    if (inFifo.exists()) {
                        java.io.FileInputStream fis = new java.io.FileInputStream(inFifo);
                        System.setIn(fis);
                        try {
                            android.system.Os.dup2(fis.getFD(), 0);
                        } catch (Exception ignored) {}
                    }
                } catch (Exception e) {
                    Log.e(TAG, "Failed to redirect stdin", e);
                }
                // minecraft can call System.exit() like it normally would now
                // we stopped intercepting it because that left zombie processes behind
                
                // samsung and android 14 keep thread stacks tight, binder threads only get 1MB
                // fabric's BundlerClassPathCapture parses lots of ASM and overflows the native stack
                // so the JNI VM gets its own 8MB thread, no more DeadObjectException crashes
                final int[] exitCode = new int[]{-1};
                Thread jvmThread = new Thread(null, () -> {
                    if (ultra) {
                        // highest priority this process can get + fast cores when the phone
                        // has little cores; Minecraft's server thread inherits it
                        try {
                            eu.kodanetwork.mchost.util.PerformanceBoost.boostCurrentThread();
                            eu.kodanetwork.mchost.util.PerformanceBoost.pinToFastCores(Process.myPid());
                        } catch (Throwable ignored) {
                        }
                    }
                    exitCode[0] = startEmbeddedJvmNative(libJvmPath, jarPath, ramMb, mainClass, workDir);
                }, "EmbeddedJVM_Main", 8 * 1024 * 1024); // 8mb stack for the JNI VM
                
                jvmThread.start();
                try {
                    jvmThread.join();
                } catch (InterruptedException e) {
                    Log.e(TAG, "JVM Main thread interrupted", e);
                }
                
                return exitCode[0];
            } catch (Throwable t) {
                Log.e(TAG, "Crash during startJvm", t);
                return -98;
            }
        }

        @Override
        public void killJvm() throws RemoteException {
            Log.i(TAG, "Killing isolated JVM process (PID " + Process.myPid() + ") gracefully");
            new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
                System.setSecurityManager(null);
                System.exit(0);
            }, 500);
        }

        @Override
        public String getInitError() throws RemoteException {
            return initError != null ? initError.toString() + " | " + initError.getMessage() : "None";
        }

        @Override
        public int getPid() throws RemoteException {
            return Process.myPid();
        }
    };

    @Override
    public IBinder onBind(Intent intent) {
        return binder;
    }
}
