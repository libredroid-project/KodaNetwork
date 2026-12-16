// SPDX-License-Identifier: GPL-3.0-only
package de.kodahosting.kodadash.core;

import com.google.gson.JsonObject;

/** Translate the same dashboard actions for pre- and post-Brigadier servers. */
final class PlayerCommand {
    private static String value(JsonObject body, String key) {
        return body.has(key) && body.get(key).isJsonPrimitive() ? body.get(key).getAsString().trim() : "";
    }

    private static String checked(String value, String pattern) {
        if (!value.matches(pattern)) throw new IllegalArgumentException("Invalid action argument");
        return value;
    }

    static String build(String name, String action, JsonObject body, boolean legacy) {
        checked(name, "[A-Za-z0-9_]{1,16}");
        String reason = value(body, "reason");
        String effect = (legacy ? "effect " : "effect give ") + name + " ";
        switch (action) {
            case "ban": case "kick":
                return action + " " + name + (reason.isEmpty() ? "" : " " + checked(reason, ".{1,256}"));
            case "unban": return "pardon " + name;
            case "op": case "deop": case "kill": return action + " " + name;
            case "whitelist": return "whitelist add " + name;
            case "unwhitelist": return "whitelist remove " + name;
            case "message": return "tell " + name + " " + checked(value(body, "message"), ".{1,512}");
            case "gamemode":
                String mode = value(body, body.has("mode") ? "mode" : "gamemode");
                return "gamemode " + checked(mode, "survival|creative|adventure|spectator") + " " + name;
            case "heal": return effect + "instant_health 1 20";
            case "feed": return effect + "saturation 1 20";
            case "starve": return effect + "hunger 30 4";
            case "xp":
                String amount = checked(value(body, "amount"), "-?[0-9]{1,9}");
                boolean levels = !"points".equals(value(body, "type"));
                return legacy ? "xp " + amount + (levels ? "L " : " ") + name
                        : "xp add " + name + " " + amount + (levels ? " levels" : " points");
            case "teleport":
                String target = value(body, "target");
                if (!target.isEmpty()) return "tp " + name + " " + checked(target, "[A-Za-z0-9_]{1,16}");
                String coord = "-?[0-9]{1,8}(\\.[0-9]+)?";
                return "tp " + name + " " + checked(value(body, "x"), coord) + " "
                        + checked(value(body, "y"), coord) + " " + checked(value(body, "z"), coord);
            case "advancements":
                if (!legacy) return "advancement revoke " + name + " everything";
                break;
            default: break;
        }
        throw new IllegalArgumentException("Unsupported action");
    }
}
