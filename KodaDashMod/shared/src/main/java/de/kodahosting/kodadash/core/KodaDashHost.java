/*
 * Copyright (c) 2026 KodaHosting
 *
 * This file is part of KodaHosting (KodaNetwork).
 * KodaHosting is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License as published by the Free Software
 * Foundation, version 3 of the License.
 *
 * KodaHosting is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License along with
 * KodaHosting. If not, see <https://www.gnu.org/licenses/>.
 *
 * SPDX-FileCopyrightText: 2026 KodaHosting
 * SPDX-License-Identifier: GPL-3.0-only
 */
package de.kodahosting.kodadash.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.io.File;
import java.util.List;

/**
 * The small surface the HTTP layer needs from a loader. Forge, Fabric and NeoForge
 * each implement this with their own server classes.
 */
public interface KodaDashHost {
    File serverDirectory();

    File dataDirectory();

    JsonObject status();

    JsonArray players();

    int applyConsoleLine(String line);

    default JsonObject execute(String line) {
        int result = applyConsoleLine(line);
        JsonObject json = new JsonObject();
        json.addProperty("ok", result >= 0);
        json.addProperty("result", result);
        return json;
    }

    List<String> complete(String input);

    String readLogTail(int lines);
}
